# NEXUS backend

Spring Boot 4.2 modular monolith (Java 21+, SQLite, Flyway, Spring Modulith). Design: [docs/01-architecture.md](../docs/01-architecture.md).

## Build and test

Needs any JDK 21+. On this machine, point `JAVA_HOME` at the JDK bundled with Android Studio:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

```powershell
.\gradlew.bat build
```

`build` compiles, runs all tests (module boundaries, database/migrations, API, OpenAPI contract drift) and produces `build\libs\nexus-backend.jar`.

When you intentionally change the API, regenerate the committed contract `shared/api/openapi.json`:

```powershell
.\gradlew.bat test -PupdateOpenApi
```

## Run

```powershell
.\gradlew.bat bootRun
```

Or run the jar directly. The server listens on port `8420`. Its data (database `nexus.db`, `logs\nexus.log` as JSON lines) goes to `./data`, or to `NEXUS_DATA_DIR` when that variable is set.

On first start, create the admin from the server PC itself (setup is refused from other machines):

```powershell
Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8420/api/v1/system/setup -ContentType application/json -Body '{"username":"admin","password":"choose-a-password","displayName":"Admin","device":{"uuid":"host-pc-0001","name":"Server PC","platform":"WINDOWS"}}'
```

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/system/info` | Server id, name, version, `setupRequired` (public) |
| `GET /api/v1/system/health` | Liveness + database check, 503 when the database is down (public) |
| `POST /api/v1/system/setup` | First administrator (once, localhost only) |
| `POST /api/v1/auth/login`, `/auth/logout`, `/auth/switch-profile`, `GET /auth/profiles` | Sessions and profiles |
| `GET /api/v1/me`, `POST /me/password` | Current session |
| `/api/v1/admin/users`, `/api/v1/admin/devices` | User and device management (admin, localhost only by default) |
| `GET /api/v1/openapi.json` | OpenAPI 3.1 contract (public) |

Everything else requires `Authorization: Bearer <token>` (or the web session cookie). Full details: [docs/03-api-contracts.md](../docs/03-api-contracts.md).

## Layout

```
src/main/java/app/nexus/
  common/    shared kernel (open module): config, SQLite data source, Instant converter, problem+json errors, request ids, OpenAPI
  system/    server identity, persisted settings, health
  identity/  users/profiles, devices, tokens, Spring Security filter chain, login throttling
src/main/resources/
  application.yaml
  db/migration/V1__initial_schema.sql   full schema from docs/02-database.md
  sql-error-codes.xml                   maps SQLite error codes to Spring's DataAccessException hierarchy
```

Feature modules (`library`, `probe`, `metadata`, `catalog`, `search`, `playback`, `progress`) are added as top-level packages, one per milestone. `ModularityTests` fails the build if a module reaches into another module's internals.

## Test media

```powershell
powershell -ExecutionPolicy Bypass -File ..\shared\fixtures\generate-fixtures.ps1 -Verify
```

This script generates a small real library with FFmpeg: MP4/MKV/WEBM/AVI/MOV files using H.264/HEVC/AV1/VP9/MPEG-4 video, AAC/E-AC3/AC3/DTS/Opus/MP3 audio, embedded and sidecar subtitles, and movie, show and anime naming. It also writes `expected.json`, and with `-Verify` checks every file with ffprobe. The output goes to `shared\fixtures\media\`, which git ignores.
