# NEXUS — System Architecture

> Status: the backend (Phases 2.1–2.6, partly), the web app (Phase 3), the desktop viewer (Phase 4.3–4.4) and the Android app (Phase 5, Android only) are implemented. See 07-roadmap.md.
> Every decision below is tied to a concrete requirement; where a trade-off exists it is stated.

## 1. Goals and non-goals

**Goals**

- One Windows PC is the single source of truth: media files, database, image cache, transcoder.
- Any device on the LAN can discover the server, browse, and stream — Direct Play first, transcode only when the client cannot play the original. There are no accounts or sign-in: the household shares one profile.
- Works fully offline after setup. Internet is only used (optionally) for metadata enrichment (TMDB, TVmaze).
- Scales to tens of thousands of files on a single household-class machine.
- Manageable entirely from a native Windows app — no terminal.

**Non-goals (for v1)**

- Remote/WAN access (designed for, not built: see §8).
- Multi-server federation, cloud sync, live TV/DVR, music/photos.
- Downloading or sourcing content of any kind. Providers only supply *metadata about files you already have*.

## 2. Key decisions

| Area | Decision | Why |
|---|---|---|
| Backend runtime | **Java 21+** (bytecode targets 21; the installer bundles a Java 25 LTS runtime), **Spring Boot 4.2**, **virtual threads on** | LTS; virtual threads make thousands of concurrent blocking I/O streams (Range requests, SSE) cheap without reactive code. Targeting 21 lets the project build with any JDK 21+ already on a dev machine. |
| Backend architecture | **Modular monolith**, boundaries enforced by **Spring Modulith** tests | One process is right for one host. Modulith gives verified module boundaries + in-process domain events, and keeps the option of extracting a module later. |
| Build | **Gradle (Kotlin DSL)** with wrapper | Same tool as the Kotlin Multiplatform app; no global install needed. |
| Database | **SQLite (WAL mode)** as the default and only v1 target; schema kept portable to PostgreSQL | Zero-install on the host, one file to back up, more than fast enough for one household (Jellyfin also uses SQLite). WAL allows concurrent readers during scans. PostgreSQL support is a later option, not a v1 deliverable — supporting two databases doubles migration and search testing. |
| Migrations | **Flyway** | Plain SQL migrations, versioned, run on startup. |
| Search | **SQLite FTS5** (trigram tokenizer) behind a `SearchIndex` interface | Instant, typo-tolerant prefix/substring search over titles, people, genres without an external engine. |
| Real-time | **Server-Sent Events** (`/api/v1/events`) | One-way server→client push is all we need (scan progress, sessions, stats). Plain HTTP, auto-reconnect in browsers, trivial in Ktor/.NET. |
| Media processing | **FFmpeg / FFprobe 7.x+** as external processes, bundled with the installer | Industry standard; process isolation means a crashing encode never takes down the server. |
| Stream security | **HMAC-signed stream URLs** (per playback session) | Stream URLs work in `<video>`, ExoPlayer and AVPlayer, which cannot all attach headers. There are no accounts; see [05-security.md](05-security.md). |
| Web | **React 19 + TypeScript + Vite**, TanStack Query + TanStack Router, Tailwind CSS v4, **hls.js** | Served by the backend itself, so browsers need no discovery. |
| Desktop | **WPF on .NET 10** (built-in Fluent theme), CommunityToolkit.Mvvm; **.NET Worker** as the Windows service host; **WebView2 + LibVLCSharp** for the viewing experience | WPF is the most stable, best-documented Windows-native UI stack with mature tray/service/installer integration; WinUI 3 still carries packaging and tooling friction for this kind of utility app. See §6. |
| Mobile | **Kotlin Multiplatform + Compose Multiplatform**, Ktor client, kotlinx.serialization, Koin, Coil 3; **Media3 ExoPlayer** (Android) and **AVPlayer** (iOS) via `expect/actual` | Shared UI + logic; native players give hardware decoding and the widest Direct Play coverage. |
| API contract | **Code-first OpenAPI** via springdoc; the generated spec is committed to `shared/api/openapi.json` and a test fails if it drifts | One source of truth; typed clients are generated for TS and C#, Kotlin DTOs are generated or checked against it. |
| Discovery | **mDNS/DNS-SD** `_nexus._tcp` + **UDP broadcast fallback** + manual IP | mDNS is the standard; broadcast covers networks/devices where multicast is filtered. |
| Packaging | **WiX Toolset** MSI: jlink'd JRE + backend jar + FFmpeg + desktop app + service | One installer, service registration and firewall rules handled natively. |

## 3. System context

```mermaid
flowchart LR
  subgraph Host["Host PC (Windows)"]
    SVC["Nexus.ServiceHost<br/>(Windows service, .NET)"] -->|supervises| BE["Nexus Backend<br/>Spring Boot, :8420"]
    BE --> DB[("SQLite<br/>nexus.db")]
    BE --> FS[["Media folders<br/>C:\, D:\, E:\ ..."]]
    BE --> FF["FFmpeg / FFprobe<br/>child processes"]
    BE --> CACHE[["Data dir<br/>images, HLS segments, logs"]]
    DESK["Nexus Desktop<br/>(WPF: dashboard + player)"] -->|HTTP + SSE localhost| BE
    DESK -->|start/stop| SVC
  end

  WEB["Browser<br/>(React SPA served by backend)"] -->|HTTP/SSE| BE
  AND["Android app<br/>(Compose MP + ExoPlayer)"] -->|HTTP/SSE| BE
  IOS["iOS app<br/>(Compose MP + AVPlayer)"] -->|HTTP/SSE| BE
  WINC["Other Windows PCs<br/>(Nexus Desktop, client mode)"] -->|HTTP/SSE| BE

  BE -. optional, metadata only .-> TMDB["TMDB / TVmaze"]
  AND & IOS & WINC -. mDNS / UDP discovery .-> BE
```

## 4. Backend module boundaries

One Gradle project, one deployable jar, packages = modules. Modules talk through **public API packages** and **domain events**; internals (`*.internal`) are not accessible across modules (verified by a Spring Modulith `ApplicationModules.verify()` test).

```mermaid
flowchart TB
  identity["identity<br/>household viewer, network security, admin-local guard"]
  library["library<br/>libraries, folders, scanner, file watcher"]
  probe["probe<br/>ffprobe, stream analysis, keyframe index"]
  catalog["catalog<br/>movies, shows, seasons, episodes, genres, people"]
  metadata["metadata<br/>filename parser, TMDB/TVmaze providers, images"]
  search["search<br/>FTS5 index"]
  playback["playback<br/>decision engine, sessions, direct play, HLS, transcode manager"]
  progress["progress<br/>watch state, history, next-up"]
  system["system<br/>settings, monitoring, logs, discovery, SSE hub"]

  library -->|MediaFileDiscovered / Changed / Missing| probe
  probe -->|MediaFileProbed| metadata
  metadata -->|ItemIdentified / ItemUpdated| catalog
  catalog -->|CatalogChanged| search
  playback --> catalog
  playback --> probe
  playback -->|PlaybackProgressed / Stopped| progress
  progress --> catalog
  library & playback & catalog -->|events| system
  identity -.Viewer + SecurityConfig.- playback
```

| Module | Owns (tables) | Exposes |
|---|---|---|
| `identity` | users (single household profile, id 1) | `Viewer` (always `Viewer.HOUSEHOLD`, injected into controllers by `ViewerConfig`), `SecurityConfig`, `AdminNetworkFilter` (library/folder management only from the server PC) |
| `library` | libraries, library_folders, scan_jobs, scan_issues | Library admin API, `ScanService`, `MediaPathResolver` (the **only** component allowed to turn a file id into a filesystem path) |
| `probe` | media_files (technical columns), media_streams, keyframe index files | `ProbeService` |
| `metadata` | media_external_ids, media_images, image cache | Provider SPI (`MetadataProvider`), identify/correct API |
| `catalog` | media_items, genres, people, link tables | Browse/detail/home APIs |
| `search` | media_search (FTS5) | Search API |
| `playback` | playback_sessions | Decision API, stream endpoints, transcode manager |
| `progress` | playback_progress, watch_history | Continue watching, history, mark played |
| `system` | server_settings | System info, dashboard stats, logs, SSE hub, discovery responders |

Internal layering per module is kept thin: `api` (controllers + DTOs) → `application` (services, transactions) → `domain` (entities, rules) → `infrastructure` (repositories, ffmpeg/HTTP adapters). No extra interfaces unless there are two implementations or a test needs a seam.

## 5. Data flow: from file on disk to "Play"

```mermaid
sequenceDiagram
  participant W as Watcher / Scheduler / Admin
  participant L as library.Scanner
  participant P as probe
  participant M as metadata
  participant C as catalog
  participant S as search
  participant E as SSE hub

  W->>L: scan(library)
  L->>L: walk folders (virtual thread per root)<br/>diff by (path, size, mtime)
  L->>E: scan.progress
  L-->>P: MediaFileDiscovered(fileId)
  P->>P: ffprobe -show_format -show_streams (bounded pool)
  P-->>M: MediaFileProbed(fileId)
  M->>M: parse filename + folder hints → candidate<br/>query provider (rate-limited, cached)
  M->>C: upsert movie / show / season / episode, link file
  C-->>S: CatalogChanged(itemIds)
  C->>E: library.changed
```

Each stage is idempotent and resumable: if the server restarts mid-scan, the next scan picks up anything not yet probed (`probe_version` / `metadata_state` columns).

## 6. Desktop: why WPF, and how it manages the server

- **Nexus.ServiceHost** (.NET Worker Service) is installed as Windows service `NexusServer` (Automatic, delayed start). It launches the backend (`jre\bin\java.exe -jar nexus-backend.jar`), restarts it with back-off if it crashes, and forwards stdout to the log directory. The installer sets the service ACL so non-elevated local users may start/stop it — the desktop app never needs a UAC prompt for routine use.
- **Nexus.Desktop** (WPF, tray-resident) talks to the backend over `http://127.0.0.1:8420` (admin endpoints are allowed from localhost), subscribes to SSE for live stats, and uses `ServiceController` for start/stop. "Start with Windows" for the tray app is an `HKCU\...\Run` entry.
- **Viewing on Windows** (built): browsing is native WPF (Home, Movies, TV Shows, Anime, search, title pages, Libraries with the folder picker), so the app does not depend on the web bundle being served. Playback is a **LibVLCSharp** window: the app reports a profile that decodes nearly everything (`selectsAudioTrack`, `highBitDepthH264`), so the server sends the original file and MKV/HEVC/DTS/PGS play without conversion; audio and subtitle tracks are switched inside libVLC. This replaces the earlier WebView2 plan, which would have needed the web app bundled into the server first.
- WinUI 3 was considered: nicer default visuals, but unpackaged-deployment, tray and service-control scenarios are better trodden in WPF, and .NET 9+ WPF ships a Fluent theme that closes most of the visual gap.

## 7. Host filesystem layout

```
C:\Program Files\Nexus\            (read-only install)
  jre\  ffmpeg\  backend\nexus-backend.jar  desktop\  servicehost\
C:\ProgramData\Nexus\              (data dir, configurable)
  nexus.db (+ -wal, -shm)
  config\application.yaml          (port, data paths; everything else lives in DB settings)
  cache\images\<hash>\<width>.webp
  cache\transcode\<sessionId>\     (HLS segments, deleted when session ends)
  cache\keyframes\<fileId>.bin
  logs\nexus.log (+ rotated, JSON lines)
  backups\
```

Media files are **never** moved, renamed or written to by Nexus.

## 8. Cross-cutting concerns

- **Security**: see [05-security.md](05-security.md).
- **Errors**: one `@RestControllerAdvice` → RFC 9457 `application/problem+json` with a stable `code` field (`LIBRARY_PATH_NOT_FOUND`, `PLAYBACK_UNSUPPORTED`, …) that clients can switch on.
- **Logging**: Spring Boot structured logging (JSON/ECS) to rotating files; a correlation id per request and per playback session; an in-memory ring buffer powers the desktop log viewer.
- **Configuration**: bootstrap config (port, data dir) in `application.yaml`; all user-facing settings in the `server_settings` table, editable via API, applied without restart where possible.
- **Testing**: JUnit 5 unit tests for parsers and the playback decision engine (pure functions, table-driven); integration tests with a real SQLite file and **real media fixtures generated by FFmpeg** (`lavfi testsrc` encoded to H.264/HEVC/AV1 × AAC/AC3/Opus × MP4/MKV/WEBM/AVI/MOV, with embedded and sidecar subtitles). No mocked streaming.
- **Remote access (future)**: the design keeps it possible — stream URLs are signed. Because the server has no sign-in, exposing it beyond the LAN would first require adding authentication or fronting it with a VPN (e.g. Tailscale) or an authenticating reverse proxy with TLS, plus bandwidth-aware defaults. Not in v1.

## 9. Capacity expectations (realistic)

| Scenario | Cost on host | Practical limit |
|---|---|---|
| Direct Play | Disk + network only, near-zero CPU (zero-copy file regions) | Network/disk bound: a 1 Gbit LAN carries ~10 concurrent 4K remuxes (~80 Mbit/s each); Wi-Fi far fewer. |
| Direct Stream (remux) | Low CPU (FFmpeg `-c copy`) | Dozens. |
| Software transcode 1080p H.264 | ~1–2 CPU cores per stream at `veryfast` | 2–4 on a modern 8-core CPU. |
| Hardware transcode (NVENC / Quick Sync / AMF) | GPU encoder | NVENC consumer cards: typically 5–8+ sessions (driver dependent). |

The transcode manager enforces a configurable concurrent-transcode limit and reports it to clients instead of letting the host fall over.
