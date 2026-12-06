-- Subtitles a viewer added to a video from the player: a subtitle file found in the library folders, or a file
-- uploaded from any device (stored under <data>/subtitles, never next to the video: media files are read-only).
CREATE TABLE added_subtitles (
  id                INTEGER PRIMARY KEY AUTOINCREMENT, -- never reused: cached conversions are keyed by id
  media_file_id     INTEGER NOT NULL REFERENCES media_files(id) ON DELETE CASCADE,
  source            TEXT NOT NULL CHECK (source IN ('LIBRARY','UPLOAD')),
  library_folder_id INTEGER REFERENCES library_folders(id) ON DELETE CASCADE,
  relative_path     TEXT NOT NULL,  -- LIBRARY: inside library_folder_id; UPLOAD: inside <data>/subtitles
  file_name         TEXT NOT NULL,  -- shown in the player
  codec             TEXT NOT NULL,
  language          TEXT,
  created_at        TEXT NOT NULL,
  CHECK (source <> 'LIBRARY' OR library_folder_id IS NOT NULL)
);
CREATE INDEX ix_added_subtitles_file ON added_subtitles(media_file_id);
