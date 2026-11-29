-- NEXUS initial schema. Design rationale: docs/02-database.md
-- Timestamps: UTC ISO-8601 TEXT with millisecond precision ("2026-11-29T10:15:00.000Z"), lexicographically sortable.

-- ============================================================ identity
CREATE TABLE users (
  id                 INTEGER PRIMARY KEY,
  username           TEXT NOT NULL UNIQUE COLLATE NOCASE,
  display_name       TEXT NOT NULL,
  password_hash      TEXT NOT NULL,
  pin_hash           TEXT,
  role               TEXT NOT NULL CHECK (role IN ('ADMIN','USER')),
  avatar_key         TEXT,
  max_content_rating TEXT,
  disabled           INTEGER NOT NULL DEFAULT 0,
  created_at         TEXT NOT NULL,
  last_login_at      TEXT
);

CREATE TABLE devices (
  id            INTEGER PRIMARY KEY,
  device_uuid   TEXT NOT NULL UNIQUE,
  name          TEXT NOT NULL,
  platform      TEXT NOT NULL CHECK (platform IN ('WEB','WINDOWS','ANDROID','IOS')),
  app_version   TEXT,
  last_ip       TEXT,
  last_seen_at  TEXT,
  blocked       INTEGER NOT NULL DEFAULT 0,
  created_at    TEXT NOT NULL
);

CREATE TABLE access_tokens (
  id            INTEGER PRIMARY KEY,
  token_hash    TEXT NOT NULL UNIQUE,
  user_id       INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  device_id     INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  created_at    TEXT NOT NULL,
  last_used_at  TEXT,
  expires_at    TEXT,
  revoked_at    TEXT
);
CREATE INDEX ix_tokens_user ON access_tokens(user_id);
CREATE INDEX ix_tokens_device ON access_tokens(device_id);

-- ============================================================ libraries & scanning
CREATE TABLE libraries (
  id                    INTEGER PRIMARY KEY,
  name                  TEXT NOT NULL UNIQUE,
  content_type          TEXT NOT NULL CHECK (content_type IN ('MOVIES','SHOWS','ANIME','MIXED')),
  default_category      TEXT CHECK (default_category IN ('MOVIE','TV','ANIME','ANIMATION','CARTOON','DOCUMENTARY','OTHER')),
  metadata_language     TEXT NOT NULL DEFAULT 'en-US',
  metadata_enabled      INTEGER NOT NULL DEFAULT 1,
  watch_enabled         INTEGER NOT NULL DEFAULT 1,
  scan_interval_minutes INTEGER,
  last_scan_at          TEXT,
  created_at            TEXT NOT NULL
);

CREATE TABLE library_folders (
  id                INTEGER PRIMARY KEY,
  library_id        INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
  path              TEXT NOT NULL UNIQUE,
  available         INTEGER NOT NULL DEFAULT 1,
  last_available_at TEXT
);
CREATE INDEX ix_library_folders_library ON library_folders(library_id);

CREATE TABLE scan_jobs (
  id             INTEGER PRIMARY KEY,
  library_id     INTEGER REFERENCES libraries(id) ON DELETE CASCADE,
  trigger        TEXT NOT NULL CHECK (trigger IN ('MANUAL','SCHEDULED','WATCHER','STARTUP')),
  status         TEXT NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
  phase          TEXT,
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
CREATE INDEX ix_scan_issues_job ON scan_issues(scan_job_id);

-- ============================================================ catalog
CREATE TABLE media_items (
  id                    INTEGER PRIMARY KEY,
  type                  TEXT NOT NULL CHECK (type IN ('MOVIE','SHOW','SEASON','EPISODE')),
  category              TEXT NOT NULL CHECK (category IN ('MOVIE','TV','ANIME','ANIMATION','CARTOON','DOCUMENTARY','OTHER')),
  library_id            INTEGER NOT NULL REFERENCES libraries(id) ON DELETE CASCADE,
  parent_id             INTEGER REFERENCES media_items(id) ON DELETE CASCADE,
  show_id               INTEGER REFERENCES media_items(id) ON DELETE CASCADE,
  title                 TEXT NOT NULL,
  sort_title            TEXT NOT NULL,
  original_title        TEXT,
  year                  INTEGER,
  overview              TEXT,
  tagline               TEXT,
  content_rating        TEXT,
  community_rating      REAL,
  runtime_minutes       INTEGER,
  premiere_date         TEXT,
  end_date              TEXT,
  status                TEXT,
  season_number         INTEGER,
  episode_number        INTEGER,
  episode_number_end    INTEGER,
  absolute_number       INTEGER,
  is_special            INTEGER NOT NULL DEFAULT 0,
  metadata_state        TEXT NOT NULL DEFAULT 'PENDING' CHECK (metadata_state IN ('PENDING','MATCHED','UNMATCHED','MANUAL','FAILED')),
  locked_fields         TEXT,
  metadata_refreshed_at TEXT,
  added_at              TEXT NOT NULL,
  updated_at            TEXT NOT NULL,
  CHECK (type <> 'MOVIE'   OR parent_id IS NULL),
  CHECK (type <> 'SHOW'    OR parent_id IS NULL),
  CHECK (type <> 'SEASON'  OR (parent_id IS NOT NULL AND season_number IS NOT NULL)),
  CHECK (type <> 'EPISODE' OR (parent_id IS NOT NULL AND show_id IS NOT NULL))
);
CREATE INDEX ix_items_browse  ON media_items(type, category, sort_title);
CREATE INDEX ix_items_added   ON media_items(type, added_at DESC);
CREATE INDEX ix_items_year    ON media_items(type, year);
CREATE INDEX ix_items_parent  ON media_items(parent_id, season_number, episode_number);
CREATE INDEX ix_items_show_ep ON media_items(show_id, season_number, episode_number);
CREATE INDEX ix_items_library ON media_items(library_id);
CREATE UNIQUE INDEX ux_season ON media_items(parent_id, season_number) WHERE type = 'SEASON';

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
  id        INTEGER PRIMARY KEY,
  name      TEXT NOT NULL,
  tmdb_id   INTEGER UNIQUE,
  image_key TEXT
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
  source_url    TEXT,
  cache_key     TEXT,
  width         INTEGER,
  height        INTEGER,
  language      TEXT,
  is_primary    INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_images_item ON media_images(media_item_id, kind, is_primary DESC);

-- ============================================================ files & streams
CREATE TABLE media_files (
  id                INTEGER PRIMARY KEY,
  library_folder_id INTEGER NOT NULL REFERENCES library_folders(id) ON DELETE CASCADE,
  media_item_id     INTEGER REFERENCES media_items(id) ON DELETE SET NULL,
  relative_path     TEXT NOT NULL,
  size_bytes        INTEGER NOT NULL,
  modified_at       TEXT NOT NULL,
  fingerprint       TEXT NOT NULL,
  status            TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','MISSING')),
  missing_since     TEXT,
  container         TEXT,
  duration_ms       INTEGER,
  bitrate           INTEGER,
  width             INTEGER,
  height            INTEGER,
  video_codec       TEXT,
  video_profile     TEXT,
  video_bit_depth   INTEGER,
  hdr_format        TEXT,
  resolution_class  TEXT,
  version_label     TEXT,
  probe_version     INTEGER NOT NULL DEFAULT 0,
  keyframes_indexed INTEGER NOT NULL DEFAULT 0,
  added_at          TEXT NOT NULL,
  UNIQUE (library_folder_id, relative_path)
);
CREATE INDEX ix_files_item        ON media_files(media_item_id);
CREATE INDEX ix_files_fingerprint ON media_files(fingerprint);
CREATE INDEX ix_files_unprobed    ON media_files(probe_version) WHERE probe_version = 0;
CREATE INDEX ix_files_resolution  ON media_files(resolution_class);

CREATE TABLE media_streams (
  id                     INTEGER PRIMARY KEY,
  media_file_id          INTEGER NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
  stream_index           INTEGER,
  type                   TEXT NOT NULL CHECK (type IN ('VIDEO','AUDIO','SUBTITLE')),
  codec                  TEXT NOT NULL,
  profile                TEXT,
  language               TEXT,
  title                  TEXT,
  channels               INTEGER,
  channel_layout         TEXT,
  sample_rate            INTEGER,
  bitrate                INTEGER,
  is_default             INTEGER NOT NULL DEFAULT 0,
  is_forced              INTEGER NOT NULL DEFAULT 0,
  is_hearing_impaired    INTEGER NOT NULL DEFAULT 0,
  is_text_subtitle       INTEGER,
  external_relative_path TEXT,
  UNIQUE (media_file_id, stream_index, external_relative_path)
);
CREATE INDEX ix_streams_file ON media_streams(media_file_id, type);

-- ============================================================ playback & progress
CREATE TABLE playback_sessions (
  id                TEXT PRIMARY KEY,
  user_id           INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  device_id         INTEGER NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
  media_item_id     INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  media_file_id     INTEGER NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
  method            TEXT NOT NULL CHECK (method IN ('DIRECT_PLAY','DIRECT_STREAM','TRANSCODE')),
  decision_json     TEXT NOT NULL,
  state             TEXT NOT NULL CHECK (state IN ('ACTIVE','PAUSED','ENDED')),
  position_ms       INTEGER NOT NULL DEFAULT 0,
  started_at        TEXT NOT NULL,
  last_heartbeat_at TEXT NOT NULL,
  ended_at          TEXT,
  bytes_served      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_sessions_active ON playback_sessions(state, last_heartbeat_at);
CREATE INDEX ix_sessions_user   ON playback_sessions(user_id);

CREATE TABLE playback_progress (
  user_id           INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  media_item_id     INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  position_ms       INTEGER NOT NULL DEFAULT 0,
  duration_ms       INTEGER,
  played            INTEGER NOT NULL DEFAULT 0,
  play_count        INTEGER NOT NULL DEFAULT 0,
  audio_language    TEXT,
  subtitle_language TEXT,
  last_played_at    TEXT,
  updated_at        TEXT NOT NULL,
  PRIMARY KEY (user_id, media_item_id)
);
CREATE INDEX ix_progress_continue ON playback_progress(user_id, last_played_at DESC) WHERE played = 0 AND position_ms > 0;

CREATE TABLE watch_history (
  id              INTEGER PRIMARY KEY,
  user_id         INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  media_item_id   INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
  device_id       INTEGER REFERENCES devices(id) ON DELETE SET NULL,
  started_at      TEXT NOT NULL,
  ended_at        TEXT,
  end_position_ms INTEGER,
  completed       INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_history_user ON watch_history(user_id, started_at DESC);
CREATE INDEX ix_history_item ON watch_history(media_item_id);

-- ============================================================ settings & search
CREATE TABLE server_settings (
  setting_key TEXT PRIMARY KEY,
  value_json  TEXT NOT NULL,
  updated_at  TEXT NOT NULL
);

CREATE VIRTUAL TABLE media_search USING fts5(
  title, original_title, people, genres, overview,
  content='', contentless_delete=1,
  tokenize='trigram remove_diacritics 1'
);
