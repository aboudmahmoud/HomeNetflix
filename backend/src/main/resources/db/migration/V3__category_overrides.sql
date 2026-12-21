-- A folder or file the viewer moved to another tab (Movies, TV Shows or Anime), whatever the library type says.
-- path is relative to the library folder with "/" separators: a folder moves everything inside it, a file just itself.
-- The longest matching path wins; moving a folder drops the moves recorded inside it.
CREATE TABLE category_overrides (
  id                INTEGER PRIMARY KEY,
  library_folder_id INTEGER NOT NULL REFERENCES library_folders(id) ON DELETE CASCADE,
  path              TEXT NOT NULL,
  kind              TEXT NOT NULL CHECK (kind IN ('MOVIES','SHOWS','ANIME')),
  created_at        TEXT NOT NULL,
  UNIQUE (library_folder_id, path)
);
