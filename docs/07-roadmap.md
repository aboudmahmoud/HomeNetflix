# NEXUS — Implementation Roadmap

Every milestone ends with something that works end-to-end against real files — no placeholder endpoints. Each has explicit exit criteria.

## 0. Prerequisites on the host PC

Checked on 2026-11-30 on this machine:

| Tool | Needed for | Status |
|---|---|---|
| JDK 21+ | backend | ✅ JDK 21 bundled with Android Studio (`C:\Program Files\Android\Android Studio\jbr`) is used for builds |
| Node.js 24 LTS + npm | web | ✅ installed |
| FFmpeg + FFprobe 7.x or newer (gyan.dev full build) | backend scanning/streaming, test fixtures | ✅ FFmpeg 9.1 installed via winget (`Gyan.FFmpeg`) |
| .NET 10 SDK | desktop | ✅ .NET SDK 10.0.404 |
| Git | everything | ✅ installed (workspace is not a git repo yet) |
| Android Studio + JDK 21, Xcode (on a Mac) | mobile | Phase 5 |

Gradle is not needed globally (wrapper). SQLite is embedded (JDBC driver).

## Phase 1 — Architecture ✅ (this set of documents)

[01 architecture](01-architecture.md) · [02 database](02-database.md) · [03 API](03-api-contracts.md) · [04 streaming & network](04-streaming-and-network.md) · [05 security](05-security.md) · [06 identification](06-media-identification.md)

## Phase 2 — Backend (priority: fully functional before any client)

| # | Milestone | Delivers | Exit criteria |
|---|---|---|---|
| 2.1 ✅ | **Skeleton** | Gradle project, Spring Boot 4, Modulith modules, SQLite + Flyway V1 schema, problem+json errors, structured logging, OpenAPI, test-fixture generator script (FFmpeg `lavfi` → MP4/MKV/WEBM/AVI/MOV × H.264/HEVC/AV1 × AAC/AC3/Opus + subtitles) | `./gradlew build` green; Modulith verify test passes; app starts and migrates a fresh DB |
| 2.2 ❌ | **Identity** — removed by owner decision (no accounts or sign-in) | Originally setup, login, tokens, devices, profiles/PIN, roles. Replaced by a single household profile (`Viewer.HOUSEHOLD`), permit-all `SecurityConfig` and the localhost-only `AdminNetworkFilter` for `/admin/**` | Admin-only-from-localhost enforcement covered by tests |
| 2.3 🟡 | **Libraries & scanner** — done except file watcher, scheduled scans, SSE (scan progress is polled) and the 50k-file benchmark | Library/folder CRUD with path validation, recursive scan, incremental diff, move detection, missing-file grace, file watcher, scheduled scans, scan jobs + SSE progress | Scanning fixture tree yields exact counts; rename = same file id; unplugged folder removes nothing; 50k synthetic empty-file tree scans in < 60 s |
| 2.4 🟡 | **Probe** — done except keyframe index (needed for 2.8) | FFprobe integration, streams, sidecar subs, keyframe index | Every fixture's codecs/tracks/duration match expected values |
| 2.5 🟡 | **Identification & metadata** — filename parser, linking and library-based categories done; TMDB/TVmaze/NFO, artwork and correction APIs open | Filename parser (table-driven tests), TMDB + TVmaze + local NFO providers, image cache, categorization, manual correction APIs | Parser suite passes; with a TMDB key, fixture names match correct ids; offline run leaves items `PENDING` and enriches later |
| 2.6 🟡 | **Catalog & search** — done (plus frame-grab thumbnails) except filters by genre/year/resolution and the 30k-item benchmark | Browse/filter/sort with keyset pagination, details, seasons/episodes, home rows, FTS5 search | Queries < 50 ms on a 30k-item generated catalog |
| 2.7 ✅ | **Direct Play + progress** | Decision engine, sessions, signed URLs, Range streaming, heartbeats, resume, played, next-up, history, cross-device SSE | VLC/browser plays + seeks fixtures via `/stream/.../file`; decision engine table tests cover every client profile |
| 2.8 🟡 | **HLS: Direct Stream + Transcode** — done except hardware-accelerated encoding (software x264 is used) | Playlist generation, on-demand segments, seek-restart, audio/sub switching, WebVTT subs, burn-in, hardware-accel detection, limits, janitor | hls.js plays MKV/HEVC/AC3 fixtures in Chrome with accurate seeking; concurrent-limit returns `409`; no orphan FFmpeg after kill |
| 2.9 🟡 | **System** — dashboard snapshot (`/admin/dashboard`: addresses, uptime, CPU/RAM/disk, active streams) and graceful shutdown done; settings API, logs API, mDNS/UDP discovery (clients scan the subnet instead) and backup open | Settings API, dashboard stats (OSHI), logs API, mDNS + UDP discovery, backup endpoint | Phone discovery app (`dns-sd`/NSD browser) sees the server; dashboard numbers match Task Manager |

## Phase 3 — Web (React)

Status (2026-11-30): 3.1–3.3 working against the real backend (verified in a browser with the fixture library); 3.5 has libraries (folder picker, scan progress). Routing uses React Router 7.

3.1 🟡 App shell (no login, setup or profile pages), typed API client generated from `shared/api/openapi.json` — done; SSE invalidation waits for the server's SSE hub (2.9), scan progress is polled meanwhile.
3.2 🟡 Home (hero + carousels), Movies/TV/Anime catalogs, sorting, infinite scroll, lazy thumbnails — done; genre/year/resolution filters wait for 2.5/2.6.
3.2a ✅ Folder view (all apps): Movies, TV Shows and Anime show the library folders as they are on disk — each folder a tile holding its sub-folders and its files in file-manager order ("Ep 2" before "Ep 10"); a file plays exactly that file. API: `GET /api/v1/folders?kind=MOVIES|SHOWS|ANIME&root=&path=`, per-file thumbnails at `/api/v1/files/{id}/thumbnail`.
3.3 ✅ Details pages (movie technical details, show with season picker and episode list), instant search.
3.4 ✅ Player: hls.js/native, custom Netflix-style controls, keyboard shortcuts, audio/subtitle/quality menus, resume prompt, up-next/autoplay, stats overlay.
3.5 🟡 Admin screens: libraries (/libraries, folder picker) done; user management removed with accounts; match fixing waits for 2.5.
**Exit:** every screen works against the real backend on the fixture library and a real personal library sample.

## Phase 4 — Desktop (WPF, .NET 10) 🟡 (nearly complete)

Built: `desktop/` (Nexus.Desktop WPF app, Nexus.ServiceHost, Nexus.Desktop.Core client library, 17 tests). Native browsing UI, Libraries + folder picker, LibVLCSharp player (direct play, audio/subtitle tracks, resume, next episode), Server dashboard, service host. Not built yet: settings page and log viewer (4.3).

4.1 ✅ `Nexus.ServiceHost` (Windows service, JVM supervision, Job Object, restart back-off).
4.2 ✅ Dashboard (status, IPs, sessions, CPU/RAM/disk, transcodes, recent scans), polled every 2 s; network throughput not shown.
4.3 🟡 Libraries & folder picker, scan controls and start-with-Windows done; settings (streaming, transcoding, metadata providers) and log viewer open.
4.4 Viewer ✅: native WPF browsing + LibVLCSharp player (replaces the WebView2 plan, see 01-architecture §6).

## Phase 5 — Mobile (KMP + Compose Multiplatform) 🟡

Built (Android): `mobile/` (shared Compose UI + Ktor client, androidApp). Wi-Fi discovery (asks for Android 17's local-network permission), home, browse, search, title/episodes, ExoPlayer with track menus, resume, next episode; 4 tests. Not built: iOS (needs a Mac to compile; platform code sits behind `expect`), seeking outside the converted range for transcoded (HLS) streams.

5.1 Shared: Ktor client, DTOs, repositories, discovery (`expect/actual`).
5.2 UI: connect/discovery, home, catalogs, details, search.
5.3 Player: Media3 ExoPlayer (Android), AVPlayer (iOS), track/quality selection, progress sync, next episode.

## Phase 6 — Integration testing

Multi-device concurrent playback (e.g. 1 transcode + 4 direct play), format matrix across all clients, subtitle/audio matrix, discovery on different routers, kill/restart recovery (service host restarts backend; clients resume), 50k-file library, DHCP address change.

## Phase 7 — Production

WiX MSI (jlink JRE, FFmpeg, backend, service, desktop, firewall rules, service ACL), auto-start, upgrade path (Flyway on upgrade, DB backup before migration), installation guide, backup/restore guide (`VACUUM INTO` + image cache), user manual, troubleshooting.

## Monorepo layout

```
backend/          Spring Boot modular monolith (Gradle)
web/              React + TS + Vite SPA (built into backend's static resources for release)
desktop/          Nexus.sln: Nexus.Desktop (WPF), Nexus.ServiceHost (Worker), Nexus.Api.Client (generated)
mobile/           KMP: shared/, composeApp/, androidApp/, iosApp/
shared/
  api/openapi.json      the contract (generated, committed, drift-checked in CI)
  fixtures/             scripts that generate test media with FFmpeg (media itself is git-ignored)
infrastructure/
  installer/            WiX project
  scripts/              dev setup, fetch FFmpeg, jlink
docs/             these documents
```

## Removed by owner decision

Accounts of every kind (users, passwords, PINs, roles, login/setup/profile switching, devices, access tokens, per-user content limits, user/device admin screens) were removed at the owner's request: "no need for account at all". Anyone on the network can browse and watch; library/folder management stays localhost-only. See [05-security.md](05-security.md).

## Open decisions (recommendation in bold)

1. Database: **SQLite only for v1** vs. supporting PostgreSQL from day one.
2. Desktop UI: **WPF** vs. WinUI 3.
3. Admin (library/folder management) from other devices: **localhost-only by default**, toggle `security.adminLocalhostOnly`.
4. Backend port: **8420** (avoids Jellyfin's 8096 / Plex's 32400 so they can coexist).
