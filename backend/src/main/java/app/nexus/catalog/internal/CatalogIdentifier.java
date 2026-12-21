package app.nexus.catalog.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import app.nexus.common.persistence.InstantAttributeConverter;
import app.nexus.library.Category;
import app.nexus.library.ContentType;
import app.nexus.library.LibraryScanHandler;
import app.nexus.library.MediaFiles;
import app.nexus.library.MediaFiles.FileView;
import app.nexus.metadata.MediaNameParser;
import app.nexus.metadata.ParsedMedia;

/**
 * Links newly scanned files to titles: parses the path, then finds or creates the movie, or the show → season →
 * episode chain. Two files of the same title (e.g. 1080p and 4K) become versions of one item. Afterwards, titles
 * without any remaining file are removed.
 */
@Component
class CatalogIdentifier implements LibraryScanHandler {

    private static final Logger log = LoggerFactory.getLogger(CatalogIdentifier.class);
    private static final int BATCH = 100;

    private final MediaFiles mediaFiles;
    private final MediaNameParser parser;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final Clock clock;

    CatalogIdentifier(MediaFiles mediaFiles, MediaNameParser parser, JdbcClient jdbc,
                      PlatformTransactionManager transactionManager, Clock clock) {
        this.mediaFiles = mediaFiles;
        this.parser = parser;
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Override
    public synchronized void afterScan(long libraryId) {
        List<FileView> unlinked = mediaFiles.unlinked(libraryId);
        for (int i = 0; i < unlinked.size(); i += BATCH) {
            List<FileView> batch = unlinked.subList(i, Math.min(unlinked.size(), i + BATCH));
            tx.executeWithoutResult(s -> batch.forEach(this::identify));
        }
        tx.executeWithoutResult(s -> prune(libraryId));
        if (!unlinked.isEmpty()) {
            log.info("Identified {} new file(s) in library {}", unlinked.size(), libraryId);
        }
    }

    /**
     * Identifies every file of a library again with the current rules. Titles keep their id when they still match;
     * when a file moves to another title, its watch progress and history go with it.
     */
    public synchronized void reidentify(long libraryId) {
        relink(libraryId, mediaFiles.unlinkForReidentification(libraryId));
    }

    /** Identifies the files of one library folder at or below {@code path} again (they were moved to another tab). */
    synchronized void reidentify(long libraryId, long libraryFolderId, String path) {
        relink(libraryId, mediaFiles.unlinkForReidentification(libraryFolderId, path));
    }

    /** Runs {@code work} while no scan is identifying files, so a move and a scan never interleave. */
    synchronized void withLibrary(Runnable work) {
        work.run();
    }

    private void relink(long libraryId, Map<Long, Long> before) {
        List<FileView> unlinked = mediaFiles.unlinked(libraryId);
        for (int i = 0; i < unlinked.size(); i += BATCH) {
            List<FileView> batch = unlinked.subList(i, Math.min(unlinked.size(), i + BATCH));
            tx.executeWithoutResult(s -> batch.forEach(this::identify));
        }
        Map<Long, Long> after = mediaFiles.links(before.keySet());
        tx.executeWithoutResult(s -> {
            Set<Long> stillUsed = new HashSet<>(after.values());
            before.forEach((fileId, oldItem) -> {
                Long newItem = after.get(fileId);
                if (newItem == null || newItem.equals(oldItem)) {
                    return;
                }
                jdbc.sql("""
                                INSERT OR IGNORE INTO playback_progress (user_id, media_item_id, position_ms, duration_ms, played,
                                  play_count, audio_language, subtitle_language, last_played_at, updated_at)
                                SELECT user_id, ?, position_ms, duration_ms, played, play_count, audio_language,
                                  subtitle_language, last_played_at, updated_at
                                FROM playback_progress WHERE media_item_id = ?""")
                        .params(newItem, oldItem).update();
                if (!stillUsed.contains(oldItem)) {
                    jdbc.sql("UPDATE watch_history SET media_item_id = ? WHERE media_item_id = ?").params(newItem, oldItem).update();
                }
            });
            prune(libraryId);
        });
        long moved = before.entrySet().stream().filter(e -> !e.getValue().equals(after.get(e.getKey()))).count();
        log.info("Identified {} file(s) of library {} again; {} moved to another title", before.size(), libraryId, moved);
    }

    private void identify(FileView file) {
        // A folder or file the viewer moved to another tab is read with that tab's rules and gets its category.
        Optional<FolderQueries.Kind> moved = CategoryOverrides.kindFor(jdbc, file.libraryFolderId(), file.relativePath());
        ContentType type = moved.map(CategoryOverrides::contentType).orElse(file.contentType());
        Category category = moved.map(CategoryOverrides::category).orElse(file.libraryCategory());
        ParsedMedia parsed = parser.parse(file.relativePath(), hint(type), rootFolderName(file.libraryFolderId()));
        long itemId = parsed.kind() == ParsedMedia.Kind.MOVIE
                ? movie(file, parsed, category != null ? category : Category.MOVIE)
                : episode(file, parsed, category != null ? category : Category.TV);
        mediaFiles.link(file.id(), itemId, parsed.edition());
        if (file.durationMs() != null) {
            jdbc.sql("UPDATE media_items SET runtime_minutes = ? WHERE id = ? AND runtime_minutes IS NULL")
                    .params((int) Math.max(1, Math.round(file.durationMs() / 60000.0)), itemId).update();
        }
    }

    /** Last part of a library folder's path ("Solo Leveling_S2"): files directly inside it take their season from it. */
    private String rootFolderName(long libraryFolderId) {
        return jdbc.sql("SELECT path FROM library_folders WHERE id = ?").param(libraryFolderId).query(String.class)
                .optional().map(FolderQueries::folderName).orElse(null);
    }

    private static MediaNameParser.Hint hint(ContentType type) {
        return switch (type) {
            case MOVIES -> MediaNameParser.Hint.MOVIE;
            case SHOWS -> MediaNameParser.Hint.EPISODE;
            case ANIME -> MediaNameParser.Hint.ANIME;
            case MIXED -> MediaNameParser.Hint.ANY;
        };
    }

    private long movie(FileView file, ParsedMedia parsed, Category category) {
        String sortTitle = MediaNameParser.sortTitle(parsed.title());
        Optional<Long> existing = jdbc.sql("""
                        SELECT id FROM media_items
                        WHERE library_id = ? AND type = 'MOVIE' AND sort_title = ? AND year IS ? AND category = ?
                        ORDER BY id LIMIT 1""")
                .params(file.libraryId(), sortTitle, parsed.year(), category.name()).query(Long.class).optional();
        if (existing.isPresent()) {
            return existing.get();
        }
        long id = insert("MOVIE", category, file.libraryId(), null, null, parsed.title(), parsed.year(),
                null, null, null, null, false);
        index(id, parsed.title());
        return id;
    }

    private long episode(FileView file, ParsedMedia parsed, Category category) {
        String showSort = MediaNameParser.sortTitle(parsed.title());
        // Same name but a different year is a different show ("Ben 10 (2005)" and "Ben 10 (2016)"); so is the same
        // show in another tab (part of it moved to Anime).
        long showId = jdbc.sql("""
                        SELECT id FROM media_items
                        WHERE library_id = ? AND type = 'SHOW' AND sort_title = ? AND year IS ? AND category = ?
                        ORDER BY id LIMIT 1""")
                .params(file.libraryId(), showSort, parsed.year(), category.name()).query(Long.class).optional()
                .orElseGet(() -> {
                    long id = insert("SHOW", category, file.libraryId(), null, null, parsed.title(), parsed.year(),
                            null, null, null, null, false);
                    index(id, parsed.title());
                    return id;
                });

        int seasonNumber = parsed.season() == null ? 1 : parsed.season();
        long seasonId = jdbc.sql("SELECT id FROM media_items WHERE type = 'SEASON' AND parent_id = ? AND season_number = ?")
                .params(showId, seasonNumber).query(Long.class).optional()
                .orElseGet(() -> insert("SEASON", category, file.libraryId(), showId, showId,
                        seasonNumber == 0 ? "Specials" : "Season " + seasonNumber, null, seasonNumber, null, null, null,
                        seasonNumber == 0));

        List<Long> candidates = parsed.episode() == null
                ? jdbc.sql("SELECT id FROM media_items WHERE type = 'EPISODE' AND parent_id = ? AND episode_number IS NULL AND title = ? ORDER BY id")
                        .params(seasonId, parsed.episodeTitle()).query(Long.class).list()
                : jdbc.sql("SELECT id FROM media_items WHERE type = 'EPISODE' AND parent_id = ? AND episode_number = ? ORDER BY id")
                        .params(seasonId, parsed.episode()).query(Long.class).list();
        Optional<Long> existingEpisode = candidates.stream().filter(id -> sameFolder(id, file.id())).findFirst();
        if (existingEpisode.isPresent()) {
            return existingEpisode.get();
        }
        String title = parsed.episodeTitle() != null ? parsed.episodeTitle()
                : parsed.episode() != null ? "Episode " + parsed.episode() : "Special";
        long episodeId = insert("EPISODE", category, file.libraryId(), seasonId, showId, title, null, seasonNumber,
                parsed.episode(), parsed.episodeEnd(), parsed.absoluteEpisode(), seasonNumber == 0);
        if (parsed.airDate() != null) {
            jdbc.sql("UPDATE media_items SET premiere_date = ? WHERE id = ?").params(parsed.airDate().toString(), episodeId).update();
        }
        // The show moves to the front of "Recently added" when it gets a new episode.
        jdbc.sql("UPDATE media_items SET updated_at = ? WHERE id = ?").params(now(), showId).update();
        return episodeId;
    }

    /**
     * Two files are versions of one episode (1080p and 4K) only when they sit in the same folder; the same number in
     * another folder is another episode (extras folders, re-releases). An episode with no file left is reused, which
     * keeps its id and watch progress when files are identified again.
     */
    private boolean sameFolder(long episodeId, long fileId) {
        List<String> dirs = jdbc.sql("""
                        SELECT f.library_folder_id || ':' || replace(f.relative_path, '\\', '/') FROM media_files f
                        WHERE f.media_item_id = ? AND f.id <> ?""")
                .params(episodeId, fileId).query(String.class).list();
        if (dirs.isEmpty()) {
            return true;
        }
        String mine = jdbc.sql("SELECT library_folder_id || ':' || replace(relative_path, '\\', '/') FROM media_files WHERE id = ?")
                .param(fileId).query(String.class).single();
        return dirs.stream().anyMatch(d -> parent(d).equals(parent(mine)));
    }

    private static String parent(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path.substring(0, path.indexOf(':') + 1) : path.substring(0, slash);
    }

    private long insert(String type, Category category, long libraryId, Long parentId, Long showId, String title,
                        Integer year, Integer season, Integer episode, Integer episodeEnd, Integer absolute,
                        boolean special) {
        KeyHolder keys = new GeneratedKeyHolder();
        String now = now();
        jdbc.sql("""
                        INSERT INTO media_items (type, category, library_id, parent_id, show_id, title, sort_title, year,
                          season_number, episode_number, episode_number_end, absolute_number, is_special, added_at, updated_at)
                        VALUES (:type, :category, :library, :parent, :show, :title, :sort, :year,
                          :season, :episode, :episodeEnd, :absolute, :special, :now, :now)""")
                .param("type", type).param("category", category.name()).param("library", libraryId)
                .param("parent", parentId).param("show", showId).param("title", title)
                .param("sort", MediaNameParser.sortTitle(title)).param("year", year).param("season", season)
                .param("episode", episode).param("episodeEnd", episodeEnd).param("absolute", absolute)
                .param("special", special ? 1 : 0).param("now", now)
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    private void index(long itemId, String title) {
        jdbc.sql("INSERT INTO media_search (rowid, title, original_title, people, genres, overview) VALUES (?, ?, '', '', '', '')")
                .params(itemId, title).update();
    }

    /** Removes titles with no file left (files are deleted after the missing-file grace period or folder removal). */
    private void prune(long libraryId) {
        jdbc.sql("""
                DELETE FROM media_items WHERE library_id = ? AND type IN ('MOVIE', 'EPISODE')
                  AND NOT EXISTS (SELECT 1 FROM media_files f WHERE f.media_item_id = media_items.id)""")
                .params(libraryId).update();
        jdbc.sql("""
                DELETE FROM media_items WHERE library_id = ? AND type = 'SEASON'
                  AND NOT EXISTS (SELECT 1 FROM media_items e WHERE e.parent_id = media_items.id)""")
                .params(libraryId).update();
        jdbc.sql("""
                DELETE FROM media_items WHERE library_id = ? AND type = 'SHOW'
                  AND NOT EXISTS (SELECT 1 FROM media_items s WHERE s.parent_id = media_items.id)""")
                .params(libraryId).update();
        jdbc.sql("DELETE FROM media_search WHERE rowid NOT IN (SELECT id FROM media_items)").update();
    }

    private String now() {
        Instant now = clock.instant();
        return InstantAttributeConverter.format(now);
    }
}
