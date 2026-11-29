package app.nexus.catalog.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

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
    public void afterScan(long libraryId) {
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

    private void identify(FileView file) {
        ParsedMedia parsed = parser.parse(file.relativePath(), hint(file.contentType()));
        long itemId = parsed.kind() == ParsedMedia.Kind.MOVIE ? movie(file, parsed) : episode(file, parsed);
        mediaFiles.link(file.id(), itemId, parsed.edition());
        if (file.durationMs() != null) {
            jdbc.sql("UPDATE media_items SET runtime_minutes = ? WHERE id = ? AND runtime_minutes IS NULL")
                    .params((int) Math.max(1, Math.round(file.durationMs() / 60000.0)), itemId).update();
        }
    }

    private static MediaNameParser.Hint hint(ContentType type) {
        return switch (type) {
            case MOVIES -> MediaNameParser.Hint.MOVIE;
            case SHOWS -> MediaNameParser.Hint.EPISODE;
            case ANIME -> MediaNameParser.Hint.ANIME;
            case MIXED -> MediaNameParser.Hint.ANY;
        };
    }

    private long movie(FileView file, ParsedMedia parsed) {
        String sortTitle = MediaNameParser.sortTitle(parsed.title());
        Optional<Long> existing = jdbc.sql("""
                        SELECT id FROM media_items
                        WHERE library_id = ? AND type = 'MOVIE' AND sort_title = ? AND year IS ?
                        ORDER BY id LIMIT 1""")
                .params(file.libraryId(), sortTitle, parsed.year()).query(Long.class).optional();
        if (existing.isPresent()) {
            return existing.get();
        }
        Category category = file.libraryCategory() != null ? file.libraryCategory() : Category.MOVIE;
        long id = insert("MOVIE", category, file.libraryId(), null, null, parsed.title(), parsed.year(),
                null, null, null, null, false);
        index(id, parsed.title());
        return id;
    }

    private long episode(FileView file, ParsedMedia parsed) {
        Category category = file.libraryCategory() != null ? file.libraryCategory() : Category.TV;
        String showSort = MediaNameParser.sortTitle(parsed.title());
        long showId = jdbc.sql("SELECT id FROM media_items WHERE library_id = ? AND type = 'SHOW' AND sort_title = ? ORDER BY id LIMIT 1")
                .params(file.libraryId(), showSort).query(Long.class).optional()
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

        Optional<Long> existingEpisode = parsed.episode() == null
                ? jdbc.sql("SELECT id FROM media_items WHERE type = 'EPISODE' AND parent_id = ? AND episode_number IS NULL AND title = ?")
                        .params(seasonId, parsed.episodeTitle()).query(Long.class).optional()
                : jdbc.sql("SELECT id FROM media_items WHERE type = 'EPISODE' AND parent_id = ? AND episode_number = ?")
                        .params(seasonId, parsed.episode()).query(Long.class).optional();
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
