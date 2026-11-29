# NEXUS — API Contracts

Base URL: `http://<host>:8420/api/v1`. JSON (UTF-8), camelCase. The authoritative machine-readable contract is the generated OpenAPI document at `/api/v1/openapi.json`, committed to `shared/api/openapi.json`. This file is the human overview; if they disagree, the spec wins and this file is fixed.

## 1. Conventions

| Topic | Rule |
|---|---|
| Auth | `Authorization: Bearer <accessToken>` for native clients; HttpOnly `nexus_session` cookie (SameSite=Strict) for the web app. Stream/image URLs carry a signed `?sig=` instead (see §8). |
| Device identity | Every request from a native client sends `X-Nexus-Device: <deviceUuid>`. |
| Errors | RFC 9457 `application/problem+json`: `{ "type", "title", "status", "detail", "code", "instance" }`. `code` is stable and machine-readable. |
| Pagination | Keyset: `?limit=50&cursor=<opaque>` → `{ "items": [...], "nextCursor": "..." \| null, "total": 1234 }`. `total` is returned only where it is cheap. |
| Time | ISO-8601 UTC strings. Media positions/durations are integer milliseconds (`positionMs`). |
| IDs | Integers, except `playbackSessionId` (UUID). Clients never receive filesystem paths, except admins in library-folder endpoints. |
| Versioning | Breaking changes → `/api/v2`. Additive fields can appear at any time; clients must ignore unknown fields. |
| Roles | 🔓 public · 👤 any signed-in user · 🛡 admin |

## 2. System and setup

| Method | Path | Role | Purpose |
|---|---|---|---|
| GET | `/system/info` | 🔓 | `{ serverId, serverName, version, setupRequired }` — used by discovery and the connect screen. |
| POST | `/system/setup` | 🔓 (only while no users exist, **only from the server PC itself**) | Create the first admin and sign in: `{ username, password, displayName, serverName?, device }` → `201` session (same shape as login). `409 SETUP_ALREADY_COMPLETED` afterwards, `403 SETUP_LOCALHOST_ONLY` from other machines. |
| GET | `/system/health` | 🔓 | Liveness for the service host. |

## 3. Identity

| Method | Path | Role | Purpose |
|---|---|---|---|
| POST | `/auth/login` | 🔓 | `{ username, password, device: { uuid, name, platform, appVersion } }` → `{ accessToken, tokenType, user, device }`. For `platform: WEB` the token is set only as the HttpOnly `nexus_session` cookie and `accessToken` is `null`. `401 INVALID_CREDENTIALS` (same message for unknown user and wrong password), `429 TOO_MANY_REQUESTS` + `Retry-After`, `403 DEVICE_BLOCKED`. |
| GET | `/auth/profiles` | 👤 | "Who's watching?" picker for a signed-in device: `[{ id, displayName, hasPin, requiresPassword }]`. |
| POST | `/auth/switch-profile` | 👤 | `{ userId, pin? }` → new session for that profile on the same device; the previous profile's token is revoked. PIN required when the profile has one (`401 INVALID_PIN`, throttled). Admin profiles without a PIN cannot be switched to (`403 PROFILE_SWITCH_NOT_ALLOWED`); they sign in with their password. |
| POST | `/auth/logout` | 👤 | Revokes the current token and clears the cookie. |
| GET | `/me` | 👤 | `{ user, device }`. |
| POST | `/me/password` | 👤 | `{ currentPassword, newPassword }`; signs out all *other* devices. |
| PATCH | `/me/preferences` | 👤 | Default audio/subtitle language, autoplay next episode, max streaming quality. *(Milestone 2.7, with playback.)* |
| GET/POST | `/admin/users` | 🛡 | List / create users `{ username, password, displayName, role, pin?, maxContentRating? }`. `409 USERNAME_TAKEN` (case-insensitive). |
| PATCH/DELETE | `/admin/users/{id}` | 🛡 | Partial update `{ displayName?, role?, password?, pin? ("" removes), maxContentRating? ("" removes), disabled? }`. Password change or disabling revokes all the user's tokens. `409 LAST_ADMIN` if it would leave no enabled administrator. |
| GET | `/admin/devices` | 🛡 | Devices with platform, app version, last IP, last seen, blocked, `signedInUsers`. |
| PATCH/DELETE | `/admin/devices/{id}` | 🛡 | `{ name?, blocked? }` — blocking revokes every token on the device and refuses new logins from it; DELETE forgets the device. |

All `/admin/**` endpoints answer only requests from the server PC itself unless the `security.adminLocalhostOnly` setting is turned off (`403 ADMIN_LOCALHOST_ONLY`).

## 4. Libraries and scanning (admin)

| Method | Path | Purpose |
|---|---|---|
| GET/POST | `/admin/libraries` | List / create `{ name, contentType, defaultCategory, metadataLanguage, scanIntervalMinutes, watchEnabled, folders: [path] }`. Paths are validated (exists, is a directory, not inside another library folder, not a system directory). |
| PATCH/DELETE | `/admin/libraries/{id}` | Update / remove (removing never touches files on disk). |
| POST | `/admin/libraries/{id}/folders` | Add a folder `{ path }`. |
| DELETE | `/admin/libraries/{id}/folders/{folderId}` | Remove a folder. |
| POST | `/admin/libraries/{id}/scan` | Queue a scan `{ mode: "INCREMENTAL" \| "FULL" \| "REFRESH_METADATA" }` → `202 { scanJobId }`. |
| POST | `/admin/libraries/scan` | Scan all libraries. |
| GET | `/admin/scan-jobs?libraryId=` | History + current progress. |
| DELETE | `/admin/scan-jobs/{id}` | Cancel a running scan. |
| GET | `/admin/scan-jobs/{id}/issues` | Unreadable / unparseable files. |
| GET | `/admin/filesystem/roots` | Drives (`C:\`, `D:\` …) with free space — for the folder picker. |
| GET | `/admin/filesystem/browse?path=` | Sub-directories only (no files) of a path, for the folder picker. |

## 5. Catalog (browse, details, home)

| Method | Path | Purpose |
|---|---|---|
| GET | `/home` | Pre-assembled rows: `[{ id: "continue-watching" \| "recently-added" \| "trending" \| "recently-watched" \| "recommended" \| "movies" \| "shows" \| "anime" \| "animation", title, items: [ItemCard] }]`. Each row is capped (20) and links to its full listing. |
| GET | `/items` | Browse/filter: `type` (MOVIE, SHOW), `category`, `genre` (multi), `yearFrom`, `yearTo`, `resolution` (SD/720p/1080p/2160p), `played` (true/false), `sort` (`title`, `-addedAt`, `-year`, `-rating`, `-lastPlayed`), `limit`, `cursor`. |
| GET | `/items/{id}` | Full detail: `ItemDetail` (below). |
| GET | `/items/{id}/seasons` | Seasons of a show with episode counts and unwatched counts. |
| GET | `/items/{id}/episodes?season=` | Episodes with thumbnails, runtime, progress, played flag. |
| GET | `/items/{id}/next-up` | Next episode to play for the current user (resume if partially watched, else next unwatched). |
| GET | `/items/{id}/similar` | Recommendations from the local library (shared genres/people, weighted by user history). |
| GET | `/genres?category=` | Genres with item counts. |
| GET | `/people/{id}` | Person + their items in the library. |
| GET | `/images/{imageKey}?w=342&sig=` | Resized WebP image, `Cache-Control: public, max-age=31536000, immutable` (key is content-addressed). |

**ItemCard** (used in all lists — small on purpose):

```json
{ "id": 812, "type": "MOVIE", "category": "ANIMATION", "title": "Spirited Away", "year": 2001,
  "posterUrl": "/api/v1/images/9f2c…?w=342&sig=…", "backdropUrl": "…",
  "progress": { "positionMs": 3120000, "durationMs": 7500000, "played": false },
  "badges": ["2160p", "HDR10"] }
```

**ItemDetail** adds: `originalTitle, overview, tagline, runtimeMinutes, contentRating, communityRating, genres[], cast[{ personId, name, character, imageUrl }], directors[], seasons[] (shows), files[{ id, versionLabel, container, sizeBytes, durationMs, video{codec,width,height,hdr,bitDepth}, audio[{index, codec, language, channels, title, default}], subtitles[{id, language, codec, forced, external, text}] }], externalIds{tmdb, imdb, tvmaze}`.

## 6. Search

| Method | Path | Purpose |
|---|---|---|
| GET | `/search?q=&limit=20&category=` | Instant search (designed for per-keystroke use, debounced 150 ms client-side): `{ items: [ItemCard], episodes: [EpisodeHit], people: [PersonHit] }`. Matches title, original title, genre, cast, year (`q=2019` or `q=matrix 1999`). |

## 7. Metadata management (admin)

| Method | Path | Purpose |
|---|---|---|
| GET | `/admin/unmatched` | Files with no item, or items with `metadataState=UNMATCHED`. |
| GET | `/admin/items/{id}/identify/candidates?q=&year=&provider=` | Search providers for candidates. |
| POST | `/admin/items/{id}/identify` | `{ provider: "TMDB", externalId: "129", type: "MOVIE" }` — re-match and refresh. |
| PATCH | `/admin/items/{id}` | Manual edits (title, year, overview, category, genres, season/episode numbers…); edited fields are locked. |
| POST | `/admin/items/{id}/refresh` | Re-fetch metadata respecting locked fields. |
| POST | `/admin/media-files/{id}/assign` | Attach a file to an item / set season+episode explicitly. |
| PUT | `/admin/items/{id}/images/{kind}` | Upload or choose artwork. |

## 8. Playback

### 8.1 Start a session (the decision API)

`POST /playback/sessions` 👤

```json
{
  "mediaItemId": 812,
  "mediaFileId": 1203,                  // optional: specific version
  "startPositionMs": null,               // null = resume from saved progress
  "audioStreamIndex": 2,                 // optional, else user language preference / default track
  "subtitleStreamId": 77,                // optional; null = off
  "maxBitrate": 20000000,                // optional quality cap (bits/s); null = original
  "deviceProfile": {
    "containers": ["mp4", "webm", "mov"],
    "videoCodecs": [{ "codec": "h264", "maxLevel": 52, "maxWidth": 3840 }, { "codec": "hevc", "maxWidth": 3840, "hdr": ["HDR10"] }, { "codec": "av1" }],
    "audioCodecs": [{ "codec": "aac", "maxChannels": 6 }, { "codec": "opus" }, { "codec": "eac3" }],
    "subtitleFormats": ["vtt"],
    "protocols": ["HTTP", "HLS"],
    "supportsAudioTrackSwitchInContainer": false
  }
}
```

Response `201`:

```json
{
  "sessionId": "5b0c6f8e-…",
  "method": "DIRECT_STREAM",
  "reasons": ["CONTAINER_NOT_SUPPORTED:matroska"],
  "streamUrl": "/api/v1/stream/5b0c6f8e-…/master.m3u8?sig=…&exp=…",
  "protocol": "HLS",
  "startPositionMs": 3120000,
  "durationMs": 7500000,
  "video": { "codec": "h264", "width": 1920, "height": 1080, "copied": true },
  "audio": { "codec": "aac", "channels": 2, "copied": false, "sourceIndex": 2 },
  "subtitles": [{ "id": 77, "language": "eng", "url": "/api/v1/stream/5b0c…/subtitles/77.vtt?sig=…", "mode": "SIDECAR" }],
  "qualities": [{ "label": "Original", "maxBitrate": null }, { "label": "1080p 8 Mbps", "maxBitrate": 8000000 }, { "label": "720p 4 Mbps", "maxBitrate": 4000000 }],
  "nextEpisode": { "id": 905, "title": "…", "seasonNumber": 1, "episodeNumber": 4 }
}
```

`409 PLAYBACK_TRANSCODE_LIMIT` if a transcode is needed but the concurrent-transcode limit is reached (client shows a clear message; it can retry with a lower quality only if that avoids transcoding — otherwise it waits).

Changing audio track, subtitle (when burn-in is involved) or quality = `PATCH /playback/sessions/{id}` with the new selection; the server returns a new `streamUrl` and the client resumes at its current position.

### 8.2 Session lifecycle

| Method | Path | Purpose |
|---|---|---|
| POST | `/playback/sessions/{id}/heartbeat` | `{ positionMs, state: "PLAYING" \| "PAUSED" \| "BUFFERING" }` every 10 s and on pause/seek. Updates progress; idle sessions (no heartbeat 60 s, no segment fetch) are reaped and their FFmpeg killed. |
| DELETE | `/playback/sessions/{id}` | `{ positionMs }` — stop; finalizes history and marks played at ≥ 90 % (configurable) or when credits start. |

### 8.3 Stream endpoints (signed URLs, no auth header required)

| Path | Description |
|---|---|
| `GET /stream/{sessionId}/file` | Direct Play. Original bytes, `Accept-Ranges: bytes`, `206 Partial Content`, correct `Content-Type`, `ETag`/`Last-Modified`. |
| `GET /stream/{sessionId}/master.m3u8` | HLS master playlist (one variant per offered quality when transcoding). |
| `GET /stream/{sessionId}/{variant}/index.m3u8` | VOD media playlist covering the full duration (enables seeking to any point). |
| `GET /stream/{sessionId}/{variant}/init.mp4` | fMP4 init segment. |
| `GET /stream/{sessionId}/{variant}/{n}.m4s` | Media segment `n`; blocks until FFmpeg produces it (with timeout). |
| `GET /stream/{sessionId}/subtitles/{streamId}.vtt` | Text subtitle converted to WebVTT (embedded or sidecar). |

URL signature: `sig = base64url(HMAC-SHA256(serverSecret, sessionId | path-prefix | exp))`, `exp` ≤ session lifetime. A signature only unlocks the file bound to that session; it cannot be used to reach any other file.

## 9. Progress and history

| Method | Path | Purpose |
|---|---|---|
| GET | `/me/continue-watching` | Partially watched movies/episodes + "next up" episodes of shows in progress. |
| PUT | `/me/progress/{itemId}` | `{ positionMs }` — manual set (e.g. offline playback sync). |
| POST / DELETE | `/me/played/{itemId}` | Mark / unmark played. On a SHOW or SEASON applies to all its episodes. |
| GET | `/me/history?cursor=` | Watch history. |
| DELETE | `/me/history/{entryId}` | Remove an entry. |

## 10. Administration and monitoring

| Method | Path | Purpose |
|---|---|---|
| GET | `/admin/dashboard` | `{ server: { uptime, version, addresses: ["192.168.1.20"], port, discoveryActive }, cpu: { percent, cores }, memory: { usedBytes, totalBytes, jvmHeapUsed }, disks: [{ mount, usedBytes, totalBytes }], network: { rxBytesPerSec, txBytesPerSec }, sessions: { active, directPlay, directStream, transcode }, scan: ScanJob \| null }` |
| GET | `/admin/sessions` | Active sessions: user, device, item, method + reasons, position, bitrate, FFmpeg speed/fps. |
| DELETE | `/admin/sessions/{id}` | Terminate a stream. |
| GET/PATCH | `/admin/settings` | Grouped settings: `server` (name, port), `network` (discovery, allowed subnets), `streaming` (max concurrent streams, per-user bitrate cap), `transcoding` (max concurrent, hardware accel `NONE\|NVENC\|QSV\|AMF`, preset, temp dir, segment length), `metadata` (TMDB API key, TVmaze on/off, language, refresh interval), `playback` (played threshold %). |
| GET | `/admin/transcoding/capabilities` | Detected FFmpeg version, available encoders, hardware-accel self-test result. |
| GET | `/admin/logs?level=&since=&cursor=` | Structured log lines. |
| POST | `/admin/search/reindex` | Rebuild search index. |
| POST | `/admin/backup` | Create a consistent DB backup (`VACUUM INTO`) in the backups dir. |

## 11. Real-time events (SSE)

`GET /events` 👤 (`text/event-stream`, heartbeat comment every 15 s). Admin-only events are only delivered to admins.

| Event | Payload | Audience |
|---|---|---|
| `scan.progress` | `{ scanJobId, libraryId, phase, filesDone, filesTotal, currentPath? }` (throttled to 2/s) | 🛡 |
| `scan.completed` | `ScanJob` summary | 🛡 |
| `library.changed` | `{ libraryId, addedItemIds[], updatedItemIds[], removedItemIds[] }` | 👤 (clients invalidate queries) |
| `progress.updated` | `{ itemId, positionMs, played }` | 👤 that user only (cross-device sync) |
| `session.started` / `session.updated` / `session.ended` | Session summary | 🛡 |
| `server.stats` | Same shape as dashboard (every 2 s while an admin is subscribed) | 🛡 |

## 12. Discovery (non-HTTP)

See [04-streaming-and-network.md](04-streaming-and-network.md#network-discovery). Discovery responses contain only `{ serverId, serverName, version, address, port }` — never library contents.
