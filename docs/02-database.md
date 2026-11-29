# NEXUS — Database Design

Target: **SQLite 3.45+** in WAL mode (`journal_mode=WAL`, `synchronous=NORMAL`, `foreign_keys=ON`, `busy_timeout=5000`), Flyway migrations in `backend/src/main/resources/db/migration`. Types are written portably (`INTEGER`, `TEXT`, `REAL`) so the same schema maps cleanly to PostgreSQL later (`BIGINT`, `TEXT`, `DOUBLE PRECISION`, `TIMESTAMPTZ`).

Conventions

- Surrogate `id INTEGER PRIMARY KEY` (SQLite rowid alias, fastest joins).
- Timestamps are fixed-width UTC ISO-8601 `TEXT` with milliseconds (`2026-11-29T10:15:00.000Z`) — fixed width keeps text order equal to time order; written by `InstantAttributeConverter`.
- Enums are `TEXT` with `CHECK` constraints.
- Filesystem paths are **never** sent to clients. Files are stored as `(library_folder_id, relative_path)`; the absolute path exists only inside `MediaPathResolver`.
- Writes from the scanner are batched (500 rows/transaction) to keep SQLite's single writer fast.

## 1. Entity overview

```mermaid
erDiagram
  libraries ||--|{ library_folders : contains
  libraries ||--o{ scan_jobs : runs
  scan_jobs ||--o{ scan_issues : reports
  library_folders ||--o{ media_files : contains
  media_items ||--o{ media_items : "parent (show>season>episode)"
  media_items ||--o{ media_files : "versions"
  media_files ||--o{ media_streams : has
  media_items ||--o{ media_item_genres : tagged
  genres ||--o{ media_item_genres : ""
  media_items ||--o{ media_item_people : credits
  people ||--o{ media_item_people : ""
  media_items ||--o{ media_external_ids : "provider ids"
  media_items ||--o{ media_images : artwork
  users ||--o{ playback_progress : tracks
  media_items ||--o{ playback_progress : ""
  users ||--o{ watch_history : ""
  users ||--o{ playback_sessions : ""
  media_files ||--o{ playback_sessions : streams
```

**Why one `media_items` table for movies, shows, seasons and episodes?** Progress, history, images, genres, search and "Continue Watching" all operate on "a thing you can see a poster for or press play on". One table with a `type` discriminator and `CHECK` constraints keeps those features uniform (one FK target instead of four). Type-specific columns are few and nullable.

## 2. Tables

### Household profile

```sql
CREATE TABLE users (
  id           INTEGER PRIMARY KEY,
  display_name TEXT NOT NULL,
  created_at   TEXT NOT NULL
);
-- the migration inserts the one household profile: (1, 'Home', now)
```

There are no accounts, passwords, PINs, roles, devices or access tokens. The single row `id = 1` ('Home') is the household profile and every viewer is that profile. Progress and history stay keyed by `user_id` so more profiles could be added later without reworking them.

### Libraries and scanning

```sql
CREATE TABLE libraries (
  id                    INTEGER PRIMARY KEY,
  name                  TEXT NOT NULL UNIQUE,
  content_type          TEXT NOT NULL CHECK (content_type IN ('MOVIES','SHOWS','ANIME','MIXED')),
  default_category      TEXT CHECK (default_category IN ('MOVIE','TV','ANIME','ANIMATION','CARTOON','DOCUMENTARY','OTHER')),
  metadata_language     TEXT NOT NULL DEFAULT 'en-US',
  metadata_enabled      INTEGER NOT NULL DEFAULT 1,
  watch_enabled         INTEGER NOT NULL DEFAULT 1, -- realtime file watcher
  scan_interval_minutes INTEGER,                    -- NULL = no scheduled scan
  last_scan_at          TEXT,
  created_at            TEXT NOT NULL
);

CREATE TABLE library_folders (
  id                INTEGER PRIMARY KEY,
  library_id        INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
  path              TEXT NOT NULL UNIQUE,           -- canonical absolute path, server-side only
  available         INTEGER NOT NULL DEFAULT 1,     -- 0 when drive unplugged / share offline
  last_available_at TEXT
);

CREATE TABLE scan_jobs (
  id             INTEGER PRIMARY KEY,
  library_id     INTEGER REFERENCES libraries(id) ON DELETE CASCADE,
  trigger        TEXT NOT NULL CHECK (trigger IN ('MANUAL','SCHEDULED','WATCHER','STARTUP')),
  status         TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
  phase          TEXT,                              -- WALKING, PROBING, IDENTIFYING
  files_total    INTEGER NOT NULL DEFAULT 0,
  files_done     INTEGER NOT NULL DEFAULT 0,
  files_added    INTEGER NOT NULL DEFAULT 0,
  files_updated  INTEGER NOT NULL DEFAULT 0,
  files_removed  INTEGER NOT NULL DEFAULT 0,
  error_count    INTEGER NOT NULL DEFAULT 0,
  started_at     TEXT,
  finished_at    TEXT
);
CREATE INDEX ix_scan_jobs_library ON scan_jobs(library_id, started_at DESC);

CREATE TABLE scan_issues (
  id            INTEGER PRIMARY KEY,
  scan_job_id   INTEGER NOT NULL REFERENCES scan_jobs(id) ON DELETE CASCADE,
  relative_path TEXT,
  severity      TEXT NOT NULL CHECK (severity IN ('WARN','ERROR')),
  message       TEXT NOT NULL
);
```

### Catalog

```sql
CREATE TABLE media_items (
  id               INTEGER PRIMARY KEY,
  type             TEXT NOT NULL CHECK (type IN ('MOVIE','SHOW','SEASON','EPISODE')),
  category         TEXT NOT NULL CHECK (category IN ('MOVIE','TV','ANIME','ANIMATION','CARTOON','DOCUMENTARY','OTHER')),
  library_id       INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
  parent_id        INTEGER REFERENCES media_items(id) ON DELETE CASCADE, -- season→show, episode→season
  show_id          INTEGER REFERENCES media_items(id) ON DELETE CASCADE, -- denormalized for episodes/seasons
  title            TEXT NOT NULL,
  sort_title       TEXT NOT NULL,                   -- "Matrix, The" style, lower-cased
  original_title   TEXT,
  year             INTEGER,
  overview         TEXT,
  tagline          TEXT,
  content_rating   TEXT,
  community_rating REAL,                            -- provider rating 0–10
  runtime_minutes  INTEGER,
  premiere_date    TEXT,
  end_date         TEXT,
  status           TEXT,                            -- show status: Continuing / Ended
  season_number    INTEGER,                         -- SEASON, EPISODE
  episode_number   INTEGER,                         -- EPISODE
  episode_number_end INTEGER,                       -- multi-episode files: S01E01-E02
  absolute_number  INTEGER,                         -- anime absolute numbering
  is_special       INTEGER NOT NULL DEFAULT 0,      -- season 0 / OVA / special
  metadata_state   TEXT NOT NULL DEFAULT 'PENDING' CHECK (metadata_state IN ('PENDING','MATCHED','UNMATCHED','MANUAL','FAILED')),
  locked_fields    TEXT,                            -- JSON array of fields edited by admin; providers never overwrite them
  metadata_refreshed_at TEXT,
  added_at         TEXT NOT NULL,                   -- drives "Recently Added"
  updated_at       TEXT NOT NULL,
  CHECK (type <> 'MOVIE'   OR parent_id IS NULL),
  CHECK (type <> 'SHOW'    OR parent_id IS NULL),
  CHECK (type <> 'SEASON'  OR (parent_id IS NOT NULL AND season_number IS NOT NULL)),
  CHECK (type <> 'EPISODE' OR (parent_id IS NOT NULL AND show_id IS NOT NULL))
);
CREATE INDEX ix_items_browse   ON media_items(type, category, sort_title);
CREATE INDEX ix_items_added    ON media_items(type, added_at DESC);
CREATE INDEX ix_items_year     ON media_items(type, year);
CREATE INDEX ix_items_parent   ON media_items(parent_id, season_number, episode_number);
CREATE INDEX ix_items_show_ep  ON media_items(show_id, season_number, episode_number);
CREATE UNIQUE INDEX ux_season  ON media_items(parent_id, season_number) WHERE type = 'SEASON';

CREATE TABLE genres (
  id   INTEGER PRIMARY KEY,
  name TEXT NOT NULL UNIQUE COLLATE NOCASE
);
CREATE TABLE media_item_genres (
  media_item_id INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  genre_id      INTEGER NOT NULL REFERENCES genres(id) ON DELETE CASCADE,
  PRIMARY KEY (media_item_id, genre_id)
);
CREATE INDEX ix_item_genres_genre ON media_item_genres(genre_id);

CREATE TABLE people (
  id          INTEGER PRIMARY KEY,
  name        TEXT NOT NULL,
  tmdb_id     INTEGER UNIQUE,
  image_key   TEXT
);
CREATE TABLE media_item_people (
  media_item_id INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  person_id     INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
  role          TEXT NOT NULL CHECK (role IN ('ACTOR','DIRECTOR','WRITER','CREATOR','VOICE')),
  character     TEXT,
  sort_order    INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (media_item_id, person_id, role)
);
CREATE INDEX ix_item_people_person ON media_item_people(person_id);

CREATE TABLE media_external_ids (
  media_item_id INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  provider      TEXT NOT NULL CHECK (provider IN ('TMDB','TVMAZE','IMDB','TVDB','ANILIST')),
  external_id   TEXT NOT NULL,
  PRIMARY KEY (media_item_id, provider)
);
CREATE INDEX ix_external_lookup ON media_external_ids(provider, external_id);

CREATE TABLE media_images (
  id            INTEGER PRIMARY KEY,
  media_item_id INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  kind          TEXT NOT NULL CHECK (kind IN ('POSTER','BACKDROP','LOGO','THUMB')),
  source        TEXT NOT NULL CHECK (source IN ('PROVIDER','LOCAL_FILE','EXTRACTED','UPLOADED')),
  source_url    TEXT,                               -- provider URL (never proxied to clients)
  cache_key     TEXT,                               -- content hash; resized variants on disk
  width         INTEGER,
  height        INTEGER,
  language      TEXT,
  is_primary    INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_images_item ON media_images(media_item_id, kind, is_primary DESC);
```

### Files and streams

```sql
CREATE TABLE media_files (
  id                 INTEGER PRIMARY KEY,
  library_folder_id  INTEGER NOT NULL REFERENCES library_folders(id) ON DELETE CASCADE,
  media_item_id      INTEGER REFERENCES media_items(id) ON DELETE SET NULL, -- NULL = unmatched
  relative_path      TEXT NOT NULL,
  size_bytes         INTEGER NOT NULL,
  modified_at        TEXT NOT NULL,                 -- filesystem mtime
  fingerprint        TEXT NOT NULL,                 -- size + xxHash of first/last 1 MiB: detects moves/renames
  status             TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','MISSING')),
  missing_since      TEXT,
  container          TEXT,                          -- mp4, matroska, avi, mov, webm
  duration_ms        INTEGER,
  bitrate            INTEGER,
  width              INTEGER,
  height             INTEGER,
  video_codec        TEXT,                          -- h264, hevc, av1, vp9, mpeg4 ...
  video_profile      TEXT,
  video_bit_depth    INTEGER,
  hdr_format         TEXT,                          -- NULL, HDR10, HDR10+, DOLBY_VISION, HLG
  resolution_class   TEXT,                          -- SD, 720p, 1080p, 2160p (filter index)
  version_label      TEXT,                          -- "Director's Cut", "4K" (multiple files per item)
  probe_version      INTEGER NOT NULL DEFAULT 0,    -- 0 = not probed; bump to force re-probe
  keyframes_indexed  INTEGER NOT NULL DEFAULT 0,
  added_at           TEXT NOT NULL,
  UNIQUE (library_folder_id, relative_path)
);
CREATE INDEX ix_files_item        ON media_files(media_item_id);
CREATE INDEX ix_files_fingerprint ON media_files(fingerprint);
CREATE INDEX ix_files_unprobed    ON media_files(probe_version) WHERE probe_version = 0;
CREATE INDEX ix_files_resolution  ON media_files(resolution_class);

CREATE TABLE media_streams (
  id                  INTEGER PRIMARY KEY,
  media_file_id       INTEGER NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
  stream_index        INTEGER,                      -- ffprobe index; NULL for sidecar subtitles
  type                TEXT NOT NULL CHECK (type IN ('VIDEO','AUDIO','SUBTITLE')),
  codec               TEXT NOT NULL,                -- aac, ac3, eac3, dts, truehd, opus, subrip, ass, hdmv_pgs_subtitle ...
  profile             TEXT,
  language            TEXT,                         -- ISO 639-2
  title               TEXT,
  channels            INTEGER,
  channel_layout      TEXT,
  sample_rate         INTEGER,
  bitrate             INTEGER,
  is_default          INTEGER NOT NULL DEFAULT 0,
  is_forced           INTEGER NOT NULL DEFAULT 0,
  is_hearing_impaired INTEGER NOT NULL DEFAULT 0,
  is_text_subtitle    INTEGER,                      -- 1 = convertible to WebVTT; 0 = bitmap (PGS/VobSub → burn-in)
  external_relative_path TEXT,                      -- sidecar .srt/.ass/.vtt next to the video
  UNIQUE (media_file_id, stream_index, external_relative_path)
);
CREATE INDEX ix_streams_file ON media_streams(media_file_id, type);
```

### Playback and progress

```sql
CREATE TABLE playback_sessions (
  id                TEXT PRIMARY KEY,               -- random UUID; also scopes stream URL signatures
  user_id           INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  media_item_id     INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  media_file_id     INTEGER NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
  method            TEXT NOT NULL CHECK (method IN ('DIRECT_PLAY','DIRECT_STREAM','TRANSCODE')),
  decision_json     TEXT NOT NULL,                  -- reasons, target codecs, bitrate, selected tracks
  state             TEXT NOT NULL CHECK (state IN ('ACTIVE','PAUSED','ENDED')),
  position_ms       INTEGER NOT NULL DEFAULT 0,
  started_at        TEXT NOT NULL,
  last_heartbeat_at TEXT NOT NULL,
  ended_at          TEXT,
  bytes_served      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_sessions_active ON playback_sessions(state, last_heartbeat_at);

CREATE TABLE playback_progress (
  user_id        INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  media_item_id  INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE, -- MOVIE or EPISODE
  position_ms    INTEGER NOT NULL DEFAULT 0,
  duration_ms    INTEGER,
  played         INTEGER NOT NULL DEFAULT 0,
  play_count     INTEGER NOT NULL DEFAULT 0,
  audio_language TEXT,                              -- remembered per item → per show preference
  subtitle_language TEXT,
  last_played_at TEXT,
  updated_at     TEXT NOT NULL,                     -- last-write-wins for cross-device sync
  PRIMARY KEY (user_id, media_item_id)
);
CREATE INDEX ix_progress_continue ON playback_progress(user_id, last_played_at DESC) WHERE played = 0 AND position_ms > 0;

CREATE TABLE watch_history (
  id             INTEGER PRIMARY KEY,
  user_id        INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  media_item_id  INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  started_at     TEXT NOT NULL,
  ended_at       TEXT,
  end_position_ms INTEGER,
  completed      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_history_user ON watch_history(user_id, started_at DESC);
CREATE INDEX ix_history_item ON watch_history(media_item_id);   -- "Trending in my library"
```

### Settings and search

```sql
CREATE TABLE server_settings (
  setting_key TEXT PRIMARY KEY,                     -- 'transcoding.maxConcurrent', 'metadata.tmdb.apiKey' ...
  value_json  TEXT NOT NULL,
  updated_at  TEXT NOT NULL
);

CREATE VIRTUAL TABLE media_search USING fts5(
  title, original_title, people, genres, overview,
  content='', contentless_delete=1,                 -- contentless (rowid = media_items.id), supports DELETE (SQLite 3.43+)
  tokenize = 'trigram remove_diacritics 1'
);
```

The search index is rebuilt incrementally from `CatalogChanged` events (only `MOVIE` and `SHOW` rows, plus episodes by title), and fully via `POST /admin/search/reindex`.

## 3. Rules that the schema enforces or supports

| Requirement | How |
|---|---|
| No duplicate files | `UNIQUE(library_folder_id, relative_path)`; moved/renamed files matched by `fingerprint` so they keep their item and watch progress. |
| No duplicate titles | Identification looks up `media_external_ids(provider, external_id)` before creating an item; two files of the same movie become two `media_files` (versions) of one item. |
| Unplugged drive does not wipe the library | Files under an unavailable `library_folder` are never marked missing. Files missing from an available folder become `MISSING`; they are deleted after a configurable grace period (default 30 days), preserving progress if they reappear. |
| Manual corrections survive refresh | `locked_fields` + `metadata_state = 'MANUAL'`. |
| Fast home screen | Each row is one indexed query: `ix_items_added`, `ix_progress_continue`, `ix_history_item`. |
| Pagination | Keyset pagination on `(sort_title, id)` / `(added_at, id)` — stable and O(log n) at any depth, no `OFFSET` scans. |
| Cross-device progress sync | One row per (profile, item) with `updated_at`; clients send heartbeats, server applies last-write-wins and pushes `progress.updated` over SSE. |
