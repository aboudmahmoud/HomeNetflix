# NEXUS — Streaming Engine and Network Discovery

## Part A — Streaming

### A1. Principle

**Never transcode what the client can play.** The server keeps a technical profile of every file (from FFprobe) and every client sends a device profile describing what it can decode. A pure, unit-tested `PlaybackDecisionEngine` compares the two and picks the cheapest method that works.

| Method | What happens | Host cost | Typical case |
|---|---|---|---|
| **DIRECT_PLAY** | Original file bytes over HTTP Range requests | ~0 CPU | Android/Windows (ExoPlayer/LibVLC play MKV/HEVC/AC3/DTS); MP4 H.264/AAC anywhere |
| **DIRECT_STREAM** | FFmpeg remuxes into fMP4 HLS; video copied (`-c:v copy`), audio copied or converted alone | Low | MKV H.264 in a browser; AC3/DTS audio → AAC for browsers; non-default audio track in a browser; iOS with MKV |
| **TRANSCODE** | FFmpeg re-encodes video (H.264, or HEVC if supported) | High | Codec unsupported (HEVC on old browsers, MPEG-4 ASP in AVI), bitrate cap below source, bitmap subtitle burn-in |

### A2. Decision engine

```mermaid
flowchart TD
  A[Session request: file + device profile + track choices + maxBitrate] --> B{Video codec/profile/level/<br/>resolution/HDR supported?}
  B -- no --> T[TRANSCODE video]
  B -- yes --> C{Bitrate within maxBitrate?}
  C -- no --> T
  C -- yes --> D{Selected subtitle is bitmap<br/>and client can't render it?}
  D -- yes --> T2[TRANSCODE with burn-in]
  D -- no --> E{Selected audio codec/channels supported?}
  E -- no --> S1[DIRECT_STREAM, audio → AAC/E-AC3]
  E -- yes --> F{Container supported, and<br/>selected audio is default track<br/>or client can switch tracks in-container?}
  F -- no --> S2[DIRECT_STREAM, all copy]
  F -- yes --> P[DIRECT_PLAY]
```

Every decision records machine-readable **reasons** (`VIDEO_CODEC_NOT_SUPPORTED:hevc`, `BITRATE_EXCEEDS_LIMIT`, `SUBTITLE_BURN_IN:hdmv_pgs_subtitle`…) that are shown in the admin dashboard and in the player's "stats for nerds".

### A3. Client profiles (how each client reports capabilities)

| Client | Player | Capability source | Expected outcome |
|---|---|---|---|
| Web (Chrome/Edge/Firefox) | `<video>` + hls.js | `MediaSource.isTypeSupported()` + `navigator.mediaCapabilities.decodingInfo()` per codec string at startup | MP4/WebM direct play; MKV → direct stream; HEVC/AC3 depend on browser/OS (Edge on Windows decodes more) |
| Web (Safari) | native HLS | same APIs | HLS everywhere; HEVC direct stream works |
| Android | Media3 ExoPlayer | `MediaCodecList` + ExoPlayer extractors (MKV, MP4, WebM, AVI partially) | Mostly direct play; DTS/TrueHD → audio-only conversion if no decoder |
| iOS | AVPlayer | static profile (MP4/MOV/HLS; H.264, HEVC; AAC, AC3, E-AC3) | MKV → direct stream; AV1 only on A17+/M3+ |
| Windows desktop | LibVLCSharp | static "everything" profile | Direct play for practically all files |

### A4. Direct Play (Range requests)

- Endpoint `GET /stream/{sessionId}/file`. Resolves the file through `MediaPathResolver` (session → file id → canonical path under a library root).
- Single-range and suffix-range (`bytes=-500`) support, `206` + `Content-Range`, `416` for invalid ranges, `If-Range`/`ETag`.
- Served via `FileChannel.transferTo` (zero-copy where the OS supports it) in bounded chunks — the file is never loaded into memory. Virtual threads make each long-lived response cheap.
- Bytes served are counted per session for the bandwidth panel.

### A5. HLS (Direct Stream and Transcode)

**Playlist first, segments on demand.** The server writes a complete VOD playlist (`#EXT-X-PLAYLIST-TYPE:VOD`, `#EXT-X-ENDLIST`) as soon as the session starts, so the player knows the full duration and can seek anywhere immediately.

- **Transcode**: segment boundaries are fixed (default 6 s). FFmpeg is started with `-force_key_frames "expr:gte(t,n_forced*6)"`, so segment `n` starts exactly at `n × 6 s`.
- **Direct Stream (video copy)**: copied video can only be cut on existing keyframes, so fixed boundaries would be wrong. On first play the `probe` module builds a **keyframe index** (`ffprobe -select_streams v:0 -skip_frame nokey -show_entries frame=pts_time` — reads only keyframes, a few seconds for a 2-hour movie on local disk), caches it in `cache/keyframes/<fileId>.bin`, and the playlist is cut on real keyframes ≈ every 6 s. Indexing is also done in the background for newly scanned files when the host is idle.
- Output is **fMP4 segments** (`-hls_segment_type fmp4`) — required for HEVC in HLS and works with hls.js, Safari, ExoPlayer, AVPlayer.
- **Seeking**: the segment handler knows which segment FFmpeg is currently producing. A request for segment `n` that is already on disk is served; one slightly ahead waits; one far away (outside a window of ~10 segments) kills FFmpeg and restarts it with `-ss <segmentStart>` `-start_number n`. This gives accurate, fast seeking without encoding the whole file.
- **Throttling**: FFmpeg runs with `-readrate 2 -readrate_initial_burst 30` (FFmpeg 6.1+) for copy jobs, and the segment handler pauses reading of FFmpeg output when it is > 2 minutes ahead of the client, so idle tabs don't burn CPU.
- **Audio/subtitle switches** in HLS restart the FFmpeg job with new `-map` arguments at the current position (client re-requests playlist via `PATCH /playback/sessions/{id}`).

Example transcode command (H.264 software, 1080p cap, AAC stereo):

```text
ffmpeg -hide_banner -nostdin -ss 1830.0 -i <file>
  -map 0:v:0 -map 0:a:1
  -c:v libx264 -preset veryfast -crf 21 -maxrate 8M -bufsize 16M -vf "scale=-2:'min(1080,ih)'"
  -force_key_frames "expr:gte(t,n_forced*6)"
  -c:a aac -ac 2 -b:a 192k
  -f hls -hls_time 6 -hls_segment_type fmp4 -hls_flags independent_segments+temp_file
  -hls_playlist_type vod -start_number 305 -hls_fmp4_init_filename init.mp4
  -hls_segment_filename <cache>/<session>/v0/%d.m4s <cache>/<session>/v0/ffmpeg.m3u8
```

(The client never sees FFmpeg's own playlist; it gets the server-generated one.)

### A6. Quality selection and "adaptive" streaming — honest scope

- **Quality selection**: offered as a list (Original, 1080p 8 Mbps, 720p 4 Mbps, 480p 1.5 Mbps). Choosing one below the source's bitrate triggers a transcode.
- **Adaptive bitrate**: real ABR needs one encode per rung running in parallel — on a home PC that multiplies CPU/GPU load by the number of rungs. v1 therefore uses **single-variant HLS** plus client-side **auto-downgrade**: if the player reports sustained buffering in heartbeats, the client (or the user) switches to the next lower quality. A multi-rung ladder is enabled only when hardware encoding is available and the admin turns it on.

### A7. Subtitles

| Source | Handling |
|---|---|
| Text (SRT, ASS/SSA, mov_text, WebVTT, embedded or sidecar `Movie.en.srt`, `Movie.en.forced.srt`) | Converted to WebVTT on demand by FFmpeg (`-map 0:s:N -c:s webvtt`), cached per file+stream. Delivered as a sidecar track — never forces a transcode. |
| ASS styling on web | v1 renders as plain WebVTT; styled rendering via JASSUB (libass WASM) in the web player is a later enhancement. Native players (ExoPlayer, LibVLC) render ASS directly in Direct Play. |
| Bitmap (PGS, VobSub, DVB) | Native players render them in Direct Play. Browsers/iOS cannot → burn-in (forces TRANSCODE). |
| Forced subtitles | Auto-selected when audio language ≠ user language preference and a forced track exists. |

### A8. Resource management

- `TranscodeManager` owns every FFmpeg process: global limit (`transcoding.maxConcurrent`, default = 2 software / 4 hardware), per-user limit, priority to the session that started first.
- Each process is started via `ProcessBuilder`. Orphans are impossible in the installed setup: `Nexus.ServiceHost` launches the JVM inside a Windows **Job Object** with `KILL_ON_JOB_CLOSE`, and FFmpeg children inherit that job — if the backend dies, Windows kills its encoders. On graceful shutdown the backend destroys them itself; PIDs are also recorded so a dev run (no service host) cleans up leftovers at startup.
- FFmpeg progress (`-progress pipe:1`) is parsed for fps/speed shown in the dashboard.
- Temp segments are deleted when the session ends; a janitor removes anything older than 1 h at startup and hourly; total transcode cache size is capped.
- **Hardware acceleration**: at startup and on settings change, `ffmpeg -hide_banner -encoders` is parsed and a 1-second test encode is run for `h264_nvenc` / `h264_qsv` / `h264_amf`. Only encoders that pass are offered.

### A9. Watch progress semantics

- Heartbeat every 10 s + on pause/seek/stop → `playback_progress` upsert.
- Played when position ≥ 90 % of duration (configurable) → `played=1`, `play_count+1`, position reset to 0, history entry completed.
- Positions < 60 s are not saved as "resume" (avoids accidental Continue Watching entries).
- **Next episode**: computed by `(season_number, episode_number)` order, skipping specials unless the user is watching specials; the player shows an "Up next" card 20 s before the end (or at credits if chapter metadata marks them).

---

## Part B — Network discovery

<a id="network-discovery"></a>

### B1. Ports

| Port | Protocol | Purpose |
|---|---|---|
| 8420 | TCP | HTTP API, web app, streams |
| 8421 | TCP | HTTPS (optional, self-signed; see security doc) |
| 5353 | UDP | mDNS (multicast 224.0.0.251) |
| 8422 | UDP | Broadcast discovery fallback |

The installer creates Windows Firewall rules for these ports **scoped to the Private network profile and local subnet** only.

### B2. mDNS / DNS-SD

- The backend advertises `Nexus on <PC name>._nexus._tcp.local.` on port 8420 using **JmDNS**, bound to each non-virtual, up, private-address interface (skips Hyper-V/WSL/VPN adapters, which otherwise cause wrong-IP advertisements).
- TXT records: `id=<serverId>`, `v=<version>`, `api=/api/v1`, `https=8421` (if enabled), `fp=<cert SHA-256>` (if HTTPS).
- Clients:
  - **Android**: `NsdManager.discoverServices("_nexus._tcp")`; requires `CHANGE_WIFI_MULTICAST_STATE` and a multicast lock during discovery.
  - **iOS**: `NWBrowser` for `_nexus._tcp`; `Info.plist` needs `NSLocalNetworkUsageDescription` and `NSBonjourServices = ["_nexus._tcp"]` (iOS 14+ local network privacy prompt).
  - **Windows desktop (client mode)**: Windows DNS-SD API (`DnsServiceBrowse`, Windows 10+) via P/Invoke, plus the UDP fallback.
  - **Web**: no discovery needed — the browser is already on the server's origin.

### B3. UDP broadcast fallback

Some routers/mesh Wi-Fi systems drop multicast. Clients also send a UDP datagram `NEXUS_DISCOVER_V1` to `255.255.255.255:8422` (and each interface's directed broadcast). The server replies unicast with JSON `{ serverId, serverName, version, address, port }`. Responses are rate-limited per source IP.

### B4. Connection flow on a client

```mermaid
sequenceDiagram
  participant App
  participant Net as LAN
  participant S as Nexus server
  App->>Net: mDNS browse _nexus._tcp  +  UDP NEXUS_DISCOVER_V1
  Net-->>App: server(s): name, address, port, id
  Note over App: user picks server<br/>(or types IP:port manually)
  App->>S: GET /api/v1/system/info
  S-->>App: serverId, version, setupRequired
  App->>S: POST /auth/login (device uuid, name, platform)
  S-->>App: accessToken
  Note over App: stores {serverId, last known address, token}<br/>in secure storage
  App->>S: GET /events (SSE), GET /home
```

The client keys saved servers by `serverId`, not IP. If the host's DHCP address changes, the next discovery round finds the same `serverId` at a new address and the app reconnects silently. Recommending a DHCP reservation is part of the installation guide.

### B5. Offline operation

No component requires internet at runtime. With metadata providers unreachable, scanning still works: items are created from filename parsing with `metadata_state=PENDING` and enriched automatically when connectivity returns.
