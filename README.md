# NEXUS — Personal Media Streaming Platform

Self-hosted, Netflix-style streaming of your own movie, TV, anime and animation library. One Windows PC is the server; every device on your LAN browses and streams from it. No cloud, no subscriptions, works offline (internet only for optional metadata).

**Status:** Backend milestones 2.1–2.2 done, 2.3–2.6 mostly done (libraries, scanning, ffprobe, filename identification, browsing, search, thumbnails). Web app shows real libraries; playback is next on the server side. See [the roadmap](docs/07-roadmap.md).

**Try it:** start the server ([backend/README.md](backend/README.md)) and the web app ([web/README.md](web/README.md)), open http://localhost:5173, create the admin account, add your media folders.

| Doc | Contents |
|---|---|
| [01 Architecture](docs/01-architecture.md) | Decisions, system context, module boundaries, desktop/service design |
| [02 Database](docs/02-database.md) | Full SQLite schema, indexes, constraints |
| [03 API contracts](docs/03-api-contracts.md) | REST endpoints, playback decision API, SSE events |
| [04 Streaming & network](docs/04-streaming-and-network.md) | Direct Play / Direct Stream / Transcode, HLS, subtitles, mDNS + UDP discovery |
| [05 Security](docs/05-security.md) | Auth, path validation, signed stream URLs |
| [06 Media identification](docs/06-media-identification.md) | Scan → probe → parse → match → categorize |
| [07 Roadmap](docs/07-roadmap.md) | Phases, milestones, exit criteria, prerequisites |

## Repository layout

```
backend/  web/  desktop/  mobile/  shared/  infrastructure/  docs/
```

| Folder | Stack | Responsibility |
|---|---|---|
| `backend` | Java 25, Spring Boot 4, SQLite, FFmpeg | Library scanning, metadata, catalog, search, streaming, progress, admin API. Single source of truth. |
| `web` | React, TypeScript, Vite, TanStack Query, Tailwind | Netflix-style browsing and playback in any browser; served by the backend. |
| `desktop` | C# .NET 10, WPF, Worker Service | Windows service host + server management dashboard + native player. |
| `mobile` | Kotlin Multiplatform, Compose Multiplatform | Android and iOS clients with native players. |
| `shared` | OpenAPI | The API contract and test-media fixture scripts. |
| `infrastructure` | WiX, scripts | Installer, dev setup, packaging. |
