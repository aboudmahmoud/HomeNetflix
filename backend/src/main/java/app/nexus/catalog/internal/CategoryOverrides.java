package app.nexus.catalog.internal;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import app.nexus.catalog.internal.FolderQueries.Kind;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.persistence.InstantAttributeConverter;
import app.nexus.library.Category;
import app.nexus.library.ContentType;

/**
 * Folders and files the viewer moved to another tab (Movies, TV Shows or Anime). A move covers everything inside a
 * folder; the most specific move wins. Moved files are identified again with the new tab's rules (an Anime folder
 * is read as episodes, a Movies folder as films), keeping their watch progress.
 */
@Service
public class CategoryOverrides {

    /**
     * SQL for the tab a file shows in, given {@code f} (media_files), {@code i} (its title) and {@code l} (its
     * library): the viewer's move if there is one, else anime titles in Anime, else by library type, and in mixed
     * libraries films in Movies and episodes in TV Shows.
     */
    static final String TAB_SQL = """
            COALESCE((SELECT o.kind FROM category_overrides o
                      WHERE o.library_folder_id = f.library_folder_id
                        AND (o.path = '' OR replace(f.relative_path, '\\', '/') = o.path
                             OR substr(replace(f.relative_path, '\\', '/'), 1, length(o.path) + 1) = o.path || '/')
                      ORDER BY length(o.path) DESC LIMIT 1),
                     CASE WHEN i.category = 'ANIME' THEN 'ANIME'
                          WHEN l.content_type = 'MOVIES' THEN 'MOVIES'
                          WHEN l.content_type = 'SHOWS' THEN 'SHOWS'
                          WHEN i.type = 'MOVIE' THEN 'MOVIES'
                          ELSE 'SHOWS' END)""";

    record Override(String path, Kind kind) {
    }

    private final JdbcClient jdbc;
    private final CatalogIdentifier identifier;
    private final Clock clock;

    CategoryOverrides(JdbcClient jdbc, CatalogIdentifier identifier, Clock clock) {
        this.jdbc = jdbc;
        this.identifier = identifier;
        this.clock = clock;
    }

    /** The tab the viewer moved this file to (directly or with a folder above it), if any. */
    static Optional<Kind> kindFor(JdbcClient jdbc, long libraryFolderId, String relativePath) {
        String path = FolderQueries.normalize(relativePath);
        return overrides(jdbc, libraryFolderId).stream()
                .filter(o -> covers(o.path(), path))
                .max((a, b) -> Integer.compare(a.path().length(), b.path().length()))
                .map(Override::kind);
    }

    /** Library type and category to identify a moved file with. */
    static ContentType contentType(Kind kind) {
        return switch (kind) {
            case MOVIES -> ContentType.MOVIES;
            case SHOWS -> ContentType.SHOWS;
            case ANIME -> ContentType.ANIME;
        };
    }

    static Category category(Kind kind) {
        return switch (kind) {
            case MOVIES -> Category.MOVIE;
            case SHOWS -> Category.TV;
            case ANIME -> Category.ANIME;
        };
    }

    /**
     * Moves a folder or file to a tab, or with {@code kind == null} puts it back where the library type says. Moves
     * recorded inside the folder are dropped: the folder moves as a whole. Returns how many files were moved.
     */
    public int move(long libraryFolderId, String rawPath, Kind kind) {
        String path = FolderQueries.normalize(rawPath);
        if (path.contains("..")) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid path.");
        }
        Long libraryId = jdbc.sql("SELECT library_id FROM library_folders WHERE id = ?").param(libraryFolderId)
                .query(Long.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Folder not found."));
        int present = jdbc.sql("""
                        SELECT COUNT(*) FROM media_files WHERE library_folder_id = :folder AND status = 'ACTIVE'
                          AND (:path = '' OR replace(relative_path, '\\', '/') = :path
                               OR substr(replace(relative_path, '\\', '/'), 1, length(:path) + 1) = :path || '/')""")
                .param("folder", libraryFolderId).param("path", path).query(Integer.class).single();
        if (present == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Nothing to move: no videos at that path.");
        }
        identifier.withLibrary(() -> {
            jdbc.sql("""
                            DELETE FROM category_overrides WHERE library_folder_id = :folder
                              AND (:path = '' OR path = :path OR substr(path, 1, length(:path) + 1) = :path || '/')""")
                    .param("folder", libraryFolderId).param("path", path).update();
            if (kind != null) {
                jdbc.sql("INSERT INTO category_overrides (library_folder_id, path, kind, created_at) VALUES (?, ?, ?, ?)")
                        .params(libraryFolderId, path, kind.name(), InstantAttributeConverter.format(clock.instant()))
                        .update();
            }
            identifier.reidentify(libraryId, libraryFolderId, path);
        });
        return present;
    }

    static List<Override> overrides(JdbcClient jdbc, long libraryFolderId) {
        return jdbc.sql("SELECT path, kind FROM category_overrides WHERE library_folder_id = ?")
                .param(libraryFolderId)
                .query((rs, n) -> new Override(rs.getString(1), Kind.valueOf(rs.getString(2)))).list();
    }

    private static boolean covers(String overridePath, String path) {
        return overridePath.isEmpty() || path.equals(overridePath) || path.startsWith(overridePath + "/");
    }
}
