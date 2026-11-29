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

There are no accounts or sign-in. Anyone who can reach the server can browse and watch; library and folder management (`/api/v1/admin/**`) is accepted only from the server PC itself (setting `security.adminLocalhostOnly`, default on).

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/system/info` | Server id, name, version |
| `GET /api/v1/system/health` | Liveness + database check, 503 when the database is down |
| `/api/v1/admin/**` | Libraries, folder picker, scans (server PC only by default) |
| `GET /api/v1/openapi.json` | OpenAPI 3.1 contract |

Stream URLs carry an HMAC signature per playback session. Full details: [docs/03-api-contracts.md](../docs/03-api-contracts.md).

## Layout

```
src/main/java/app/nexus/
  common/    shared kernel (open module): config, SQLite data source, Instant converter, problem+json errors, request ids, OpenAPI
  system/    server identity, persisted settings, health
  identity/  household `Viewer`, Spring Security config (permit-all API), localhost-only admin filter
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
