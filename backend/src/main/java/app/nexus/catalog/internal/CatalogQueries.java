package app.nexus.catalog.internal;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.library.MediaFiles;
import app.nexus.library.MediaFiles.FileView;
import app.nexus.library.MediaFiles.StreamView;

/**
 * Read model for browsing. Only titles with at least one ACTIVE file are visible: a title whose files are missing
 * (drive unplugged, file deleted) disappears from browsing but keeps its watch history for the grace period.
 * Pagination is keyset-based, so deep pages cost the same as the first.
 */
@Service
public class CatalogQueries {

    private static final String MOVIE_VISIBLE =
            "EXISTS (SELECT 1 FROM media_files f WHERE f.media_item_id = i.id AND f.status = 'ACTIVE')";
    private static final String SHOW_VISIBLE = """
            EXISTS (SELECT 1 FROM media_items e JOIN media_files f ON f.media_item_id = e.id
                    WHERE e.show_id = i.id AND f.status = 'ACTIVE')""";
    private static final String VISIBLE =
            "((i.type = 'MOVIE' AND " + MOVIE_VISIBLE + ") OR (i.type = 'SHOW' AND " + SHOW_VISIBLE + "))";
    private static final String CARD_COLUMNS = """
            i.id, i.type, i.category, i.title, i.year, i.added_at, i.updated_at, i.sort_title,
            CASE WHEN i.type = 'MOVIE' THEN (SELECT f.resolution_class FROM media_files f
                 WHERE f.media_item_id = i.id AND f.status = 'ACTIVE' ORDER BY f.height DESC LIMIT 1) END AS resolution,
            CASE WHEN i.type = 'MOVIE' THEN (SELECT MAX(f.duration_ms) FROM media_files f
                 WHERE f.media_item_id = i.id AND f.status = 'ACTIVE') END AS duration_ms,
            CASE WHEN i.type = 'SHOW' THEN (SELECT COUNT(DISTINCT e.id) FROM media_items e JOIN media_files f
                 ON f.media_item_id = e.id WHERE e.show_id = i.id AND f.status = 'ACTIVE') END AS episode_count,
            CASE WHEN i.type = 'SHOW' THEN (SELECT COUNT(*) FROM media_items s
                 WHERE s.parent_id = i.id AND s.type = 'SEASON') END AS season_count""";

    private final JdbcClient jdbc;
    private final MediaFiles mediaFiles;

    CatalogQueries(JdbcClient jdbc, MediaFiles mediaFiles) {
        this.jdbc = jdbc;
        this.mediaFiles = mediaFiles;
    }

    // ------------------------------------------------------------------ models

    /**
     * @param subtitle extra line for episode cards in "Continue Watching" ("S1 E2 · Pilot"), else null
     * @param progress watched fraction 0..1 for "Continue Watching" cards, else null
     */
    public record ItemCard(long id, String type, String category, String title, Integer year, String addedAt,
                           String resolution, Long durationMs, Integer episodeCount, Integer seasonCount,
                           String thumbnailUrl, String subtitle, Double progress) {
    }

    /** The signed-in profile's progress on a movie or episode. */
    public record UserProgress(long positionMs, Long durationMs, boolean played) {
    }

    /** An episode to play next, with where to resume it. */
    public record EpisodeRef(long id, String title, int seasonNumber, Integer episodeNumber, long positionMs) {
    }

    public record Page(List<ItemCard> items, String nextCursor, int total) {
    }

    public record SeasonSummary(long id, int seasonNumber, String title, int episodeCount, String thumbnailUrl) {
    }

    public record EpisodeSummary(long id, int seasonNumber, Integer episodeNumber, Integer episodeNumberEnd,
                                 Integer absoluteNumber, String title, String airDate, Long durationMs,
                                 String resolution, String thumbnailUrl, long positionMs, boolean played) {
    }

    public record FileDetail(long id, String fileName, String container, long sizeBytes, Long durationMs,
                             String versionLabel, VideoDetail video, List<StreamView> audio,
                             List<StreamView> subtitles) {
    }

    public record VideoDetail(String codec, Integer width, Integer height, Integer bitDepth, String hdr,
                              String resolution) {
    }

    public record ItemDetail(long id, String type, String category, String title, String originalTitle, Integer year,
                             String overview, Integer runtimeMinutes, String addedAt, Long showId, String showTitle,
                             Integer seasonNumber, Integer episodeNumber, String thumbnailUrl,
                             List<FileDetail> files, List<SeasonSummary> seasons, UserProgress progress,
                             EpisodeRef nextUp) {
    }

    public record HomeRow(String id, String title, List<ItemCard> items) {
    }

    public enum Sort { TITLE, RECENT, YEAR }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public Page browse(String type, String category, Sort sort, String cursor, int limit) {
        StringBuilder where = new StringBuilder(" WHERE i.type IN ('MOVIE','SHOW') AND " + VISIBLE);
        Map<String, Object> params = new LinkedHashMap<>();
        if (type != null) {
            where.append(" AND i.type = :type");
            params.put("type", type);
        }
        if (category != null) {
            where.append(" AND i.category = :category");
            params.put("category", category);
        }
        int total = jdbc.sql("SELECT COUNT(*) FROM media_items i" + where).params(params).query(Integer.class).single();

        String[] keys = decodeCursor(cursor);
        String order;
        switch (sort) {
            case RECENT -> {
                order = " ORDER BY i.updated_at DESC, i.id DESC";
                if (keys != null) {
                    where.append(" AND (i.updated_at < :k OR (i.updated_at = :k AND i.id < :kid))");
                }
            }
            case YEAR -> {
                order = " ORDER BY COALESCE(i.year, 0) DESC, i.id DESC";
                if (keys != null) {
                    where.append(" AND (COALESCE(i.year, 0) < :k OR (COALESCE(i.year, 0) = :k AND i.id < :kid))");
                }
            }
            default -> {
                order = " ORDER BY i.sort_title, i.id";
                if (keys != null) {
                    where.append(" AND (i.sort_title > :k OR (i.sort_title = :k AND i.id > :kid))");
                }
            }
        }
        if (keys != null) {
            params.put("k", sort == Sort.YEAR ? (Object) Integer.valueOf(keys[0]) : keys[0]);
            params.put("kid", Long.valueOf(keys[1]));
        }
        params.put("limit", limit + 1);
        List<CardRow> rows = jdbc.sql("SELECT " + CARD_COLUMNS + " FROM media_items i" + where + order + " LIMIT :limit")
                .params(params).query(CARD_ROW).list();
        String next = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            CardRow last = rows.getLast();
            String key = switch (sort) {
                case RECENT -> last.updatedAt();
                case YEAR -> String.valueOf(last.card().year() == null ? 0 : last.card().year());
                case TITLE -> last.sortTitle();
            };
            next = encodeCursor(key, last.card().id());
        }
        return new Page(rows.stream().map(CardRow::card).toList(), next, total);
    }

    @Transactional(readOnly = true)
    public List<HomeRow> home(long userId) {
        List<HomeRow> rows = new ArrayList<>();
        List<ItemCard> continueWatching = continueWatching(userId, 20);
        if (!continueWatching.isEmpty()) {
            rows.add(new HomeRow("continue-watching", "Continue Watching", continueWatching));
        }
        addRow(rows, "recently-added", "Recently Added", null, null);
        addRow(rows, "movies", "Movies", "MOVIE", "MOVIE");
        addRow(rows, "shows", "TV Shows", "SHOW", "TV");
        addRow(rows, "anime", "Anime", null, "ANIME");
        addRow(rows, "animation", "Animation", null, "ANIMATION");
        addRow(rows, "cartoons", "Cartoons", null, "CARTOON");
        addRow(rows, "documentaries", "Documentaries", null, "DOCUMENTARY");
        return rows;
    }

    private void addRow(List<HomeRow> rows, String id, String title, String type, String category) {
        List<ItemCard> items = browse(type, category, Sort.RECENT, null, 20).items();
        if (!items.isEmpty()) {
            rows.add(new HomeRow(id, title, items));
        }
    }

    @Transactional(readOnly = true)
    public List<ItemCard> search(String query, int limit) {
        String q = query == null ? "" : query.strip();
        if (q.isEmpty()) {
            return List.of();
        }
        if (q.codePointCount(0, q.length()) >= 3) {
            String match = "\"" + q.replace("\"", "\"\"") + "\"";
            return jdbc.sql("SELECT " + CARD_COLUMNS + """
                             FROM media_search s JOIN media_items i ON i.id = s.rowid
                            WHERE media_search MATCH :q AND i.type IN ('MOVIE','SHOW') AND""" + " " + VISIBLE
                            + " ORDER BY s.rank LIMIT :limit")
                    .param("q", match).param("limit", limit).query(CARD_ROW).list()
                    .stream().map(CardRow::card).toList();
        }
        return jdbc.sql("SELECT " + CARD_COLUMNS + " FROM media_items i WHERE i.type IN ('MOVIE','SHOW') AND "
                        + VISIBLE + " AND i.sort_title LIKE :prefix ESCAPE '\\' ORDER BY i.sort_title LIMIT :limit")
                .param("prefix", q.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%")
                .param("limit", limit).query(CARD_ROW).list().stream().map(CardRow::card).toList();
    }

    /**
     * Partially watched movies, plus the next episode of every show the profile has been watching (the episode in
     * progress, or the one after the last finished episode). Ordered by most recent activity.
     */
    @Transactional(readOnly = true)
    public List<ItemCard> continueWatching(long userId, int limit) {
        record Activity(long itemId, String type, Long showId, String lastPlayedAt) {
        }
        List<Activity> recent = jdbc.sql("""
                        SELECT p.media_item_id, i.type, i.show_id, p.last_played_at FROM playback_progress p
                        JOIN media_items i ON i.id = p.media_item_id
                        WHERE p.user_id = ? AND p.last_played_at IS NOT NULL
                        ORDER BY p.last_played_at DESC LIMIT 200""")
                .param(userId)
                .query((rs, n) -> new Activity(rs.getLong(1), rs.getString(2), longOrNull(rs, "show_id"), rs.getString(4)))
                .list();
        List<ItemCard> cards = new ArrayList<>();
        java.util.Set<Long> seenShows = new java.util.HashSet<>();
        for (Activity a : recent) {
            if (cards.size() >= limit) {
                break;
            }
            if (a.type().equals("MOVIE")) {
                Optional<UserProgress> p = progress(userId, a.itemId());
                if (p.isPresent() && !p.get().played() && p.get().positionMs() > 0) {
                    movieCard(a.itemId(), p.get()).ifPresent(cards::add);
                }
            } else if (a.type().equals("EPISODE") && a.showId() != null && seenShows.add(a.showId())) {
                nextUp(userId, a.showId(), false).ifPresent(ep -> episodeCard(ep, userId).ifPresent(cards::add));
            }
        }
        return cards;
    }

    private Optional<ItemCard> movieCard(long movieId, UserProgress p) {
        return jdbc.sql("SELECT " + CARD_COLUMNS + " FROM media_items i WHERE i.id = ? AND " + VISIBLE)
                .param(movieId).query(CARD_ROW).optional().map(row -> {
                    ItemCard c = row.card();
                    Double fraction = p.durationMs() == null || p.durationMs() == 0 ? null
                            : Math.min(1.0, (double) p.positionMs() / p.durationMs());
                    return new ItemCard(c.id(), c.type(), c.category(), c.title(), c.year(), c.addedAt(), c.resolution(),
                            c.durationMs(), null, null, c.thumbnailUrl(), null, fraction);
                });
    }

    private Optional<ItemCard> episodeCard(EpisodeRef ep, long userId) {
        return jdbc.sql("""
                        SELECT e.id, e.category, e.season_number, e.episode_number, e.title, s.title AS show_title, s.year,
                          e.added_at, (SELECT MAX(f.duration_ms) FROM media_files f WHERE f.media_item_id = e.id
                                       AND f.status = 'ACTIVE') AS duration_ms
                        FROM media_items e JOIN media_items s ON s.id = e.show_id WHERE e.id = ?""")
                .param(ep.id())
                .query((rs, n) -> {
                    Long duration = longOrNull(rs, "duration_ms");
                    Double fraction = ep.positionMs() > 0 && duration != null && duration > 0
                            ? Math.min(1.0, (double) ep.positionMs() / duration) : null;
                    String code = episodeCode(rs.getInt("season_number"), intOrNull(rs, "episode_number"));
                    return new ItemCard(rs.getLong("id"), "EPISODE", rs.getString("category"), rs.getString("show_title"),
                            intOrNull(rs, "year"), rs.getString("added_at"), null, duration, null, null,
                            thumbnailUrl(rs.getLong("id")), code + " · " + rs.getString("title"), fraction);
                })
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<UserProgress> progress(long userId, long itemId) {
        return jdbc.sql("SELECT position_ms, duration_ms, played FROM playback_progress WHERE user_id = ? AND media_item_id = ?")
                .params(userId, itemId)
                .query((rs, n) -> new UserProgress(rs.getLong(1), longOrNull(rs, "duration_ms"), rs.getInt(3) == 1))
                .optional();
    }

    /** Ordered, playable episodes of a show with this profile's progress. Specials come last. */
    private List<EpisodeSummary> orderedEpisodes(long showId, long userId) {
        return episodes(showId, null, userId);
    }

    /**
     * What "Play" on a show should start: the episode in progress (most recent), else the first unwatched episode
     * after the last finished one, else — when nothing was watched or the show is finished and {@code wrap} is set —
     * the first episode. Specials are only chosen when the show has nothing else.
     */
    @Transactional(readOnly = true)
    public Optional<EpisodeRef> nextUp(long userId, long showId, boolean wrap) {
        List<EpisodeSummary> all = orderedEpisodes(showId, userId);
        List<EpisodeSummary> regular = all.stream().filter(e -> e.seasonNumber() != 0).toList();
        List<EpisodeSummary> episodes = regular.isEmpty() ? all : regular;
        if (episodes.isEmpty()) {
            return Optional.empty();
        }
        record Played(long id, boolean played, long position, String at) {
        }
        Map<Long, Played> activity = new java.util.HashMap<>();
        jdbc.sql("""
                        SELECT p.media_item_id, p.played, p.position_ms, p.last_played_at FROM playback_progress p
                        JOIN media_items e ON e.id = p.media_item_id
                        WHERE p.user_id = ? AND e.show_id = ? AND p.last_played_at IS NOT NULL""")
                .params(userId, showId)
                .query((rs, n) -> new Played(rs.getLong(1), rs.getInt(2) == 1, rs.getLong(3), rs.getString(4)))
                .list().forEach(p -> activity.put(p.id(), p));

        Played latest = activity.values().stream().max(java.util.Comparator.comparing(Played::at)).orElse(null);
        if (latest == null) {
            return Optional.of(ref(episodes.getFirst(), 0));
        }
        int index = indexOf(episodes, latest.id());
        if (!latest.played() && index >= 0) {
            // Started but not finished (even if stopped too early to keep a resume point): still the one to watch.
            return Optional.of(ref(episodes.get(index), latest.position()));
        }
        for (int i = Math.max(0, index + 1); i < episodes.size(); i++) {
            if (!episodes.get(i).played()) {
                return Optional.of(ref(episodes.get(i), episodes.get(i).positionMs()));
            }
        }
        return wrap ? Optional.of(ref(episodes.getFirst(), 0)) : Optional.empty();
    }

    /** The episode after this one (same ordering as the episode list), for "Next episode" in the player. */
    @Transactional(readOnly = true)
    public Optional<EpisodeRef> episodeAfter(long episodeId, long userId) {
        Long showId = jdbc.sql("SELECT show_id FROM media_items WHERE id = ? AND type = 'EPISODE'").param(episodeId)
                .query(Long.class).optional().orElse(null);
        if (showId == null) {
            return Optional.empty();
        }
        List<EpisodeSummary> all = orderedEpisodes(showId, userId);
        int index = indexOf(all, episodeId);
        if (index < 0 || index + 1 >= all.size()) {
            return Optional.empty();
        }
        EpisodeSummary next = all.get(index + 1);
        if (next.seasonNumber() == 0 && all.get(index).seasonNumber() != 0) {
            return Optional.empty(); // don't roll from the last regular episode into specials
        }
        return Optional.of(ref(next, next.played() ? 0 : next.positionMs()));
    }

    private static int indexOf(List<EpisodeSummary> episodes, long id) {
        for (int i = 0; i < episodes.size(); i++) {
            if (episodes.get(i).id() == id) {
                return i;
            }
        }
        return -1;
    }

    private static EpisodeRef ref(EpisodeSummary e, long position) {
        return new EpisodeRef(e.id(), e.title(), e.seasonNumber(), e.episodeNumber(), position);
    }

    static String episodeCode(int season, Integer episode) {
        if (episode == null) {
            return season == 0 ? "Special" : "S" + season;
        }
        return (season == 0 ? "Special " : "S" + season + " ") + "E" + episode;
    }

    @Transactional(readOnly = true)
    public ItemDetail detail(long id, long userId) {
        Map<String, Object> item = jdbc.sql("""
                        SELECT i.*, show.title AS show_title FROM media_items i
                        LEFT JOIN media_items show ON show.id = i.show_id WHERE i.id = ?""")
                .param(id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Title not found."));
        String type = (String) item.get("type");
        List<FileDetail> files = List.of();
        List<SeasonSummary> seasons = List.of();
        if (type.equals("MOVIE") || type.equals("EPISODE")) {
            files = files(List.of(id));
            if (files.isEmpty()) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Title not found.");
            }
        } else if (type.equals("SHOW")) {
            seasons = seasons(id);
            if (seasons.isEmpty()) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Title not found.");
            }
        }
        return new ItemDetail(id, type, (String) item.get("category"), (String) item.get("title"),
                (String) item.get("original_title"), integer(item.get("year")), (String) item.get("overview"),
                integer(item.get("runtime_minutes")), (String) item.get("added_at"), longValue(item.get("show_id")),
                (String) item.get("show_title"), integer(item.get("season_number")), integer(item.get("episode_number")),
                thumbnailUrl(id), files, seasons,
                type.equals("MOVIE") || type.equals("EPISODE") ? progress(userId, id).orElse(null) : null,
                type.equals("SHOW") ? nextUp(userId, id, true).orElse(null) : null);
    }

    @Transactional(readOnly = true)
    public Optional<String> typeOf(long id) {
        return jdbc.sql("SELECT type FROM media_items WHERE id = ?").param(id).query(String.class).optional();
    }

    @Transactional(readOnly = true)
    public List<SeasonSummary> seasons(long showId) {
        return jdbc.sql("""
                        SELECT s.id, s.season_number, s.title,
                          (SELECT COUNT(DISTINCT e.id) FROM media_items e JOIN media_files f ON f.media_item_id = e.id
                            WHERE e.parent_id = s.id AND f.status = 'ACTIVE') AS episodes
                        FROM media_items s WHERE s.parent_id = ? AND s.type = 'SEASON'
                        ORDER BY CASE WHEN s.season_number = 0 THEN 1 ELSE 0 END, s.season_number""")
                .param(showId)
                .query((rs, n) -> new SeasonSummary(rs.getLong("id"), rs.getInt("season_number"), rs.getString("title"),
                        rs.getInt("episodes"), thumbnailUrl(rs.getLong("id"))))
                .list().stream().filter(s -> s.episodeCount() > 0).toList();
    }

    @Transactional(readOnly = true)
    public List<EpisodeSummary> episodes(long showId, Integer seasonNumber, long userId) {
        return jdbc.sql("""
                        SELECT e.id, e.season_number, e.episode_number, e.episode_number_end, e.absolute_number, e.title,
                          e.premiere_date,
                          COALESCE((SELECT p.position_ms FROM playback_progress p WHERE p.media_item_id = e.id AND p.user_id = :user), 0) AS position_ms,
                          COALESCE((SELECT p.played FROM playback_progress p WHERE p.media_item_id = e.id AND p.user_id = :user), 0) AS played,
                          (SELECT MAX(f.duration_ms) FROM media_files f WHERE f.media_item_id = e.id AND f.status = 'ACTIVE') AS duration_ms,
                          (SELECT f.resolution_class FROM media_files f WHERE f.media_item_id = e.id AND f.status = 'ACTIVE'
                             ORDER BY f.height DESC LIMIT 1) AS resolution
                        FROM media_items e
                        WHERE e.show_id = :show AND e.type = 'EPISODE' AND (:season IS NULL OR e.season_number = :season)
                          AND EXISTS (SELECT 1 FROM media_files f WHERE f.media_item_id = e.id AND f.status = 'ACTIVE')
                        ORDER BY CASE WHEN e.season_number = 0 THEN 1 ELSE 0 END, e.season_number,
                          COALESCE(e.episode_number, 100000), e.title""")
                .param("show", showId).param("season", seasonNumber).param("user", userId)
                .query((rs, n) -> new EpisodeSummary(rs.getLong("id"), rs.getInt("season_number"),
                        intOrNull(rs, "episode_number"),
                        intOrNull(rs, "episode_number_end"),
                        intOrNull(rs, "absolute_number"), rs.getString("title"),
                        rs.getString("premiere_date"), longOrNull(rs, "duration_ms"),
                        rs.getString("resolution"), thumbnailUrl(rs.getLong("id")),
                        rs.getLong("position_ms"), rs.getInt("played") == 1))
                .list();
    }

    private List<FileDetail> files(List<Long> itemIds) {
        List<FileView> files = mediaFiles.activeFilesForItems(itemIds);
        Map<Long, List<StreamView>> streams = mediaFiles.streamsForFiles(files.stream().map(FileView::id).toList());
        return files.stream().map(f -> {
            List<StreamView> s = streams.getOrDefault(f.id(), List.of());
            String name = f.relativePath().replaceAll(".*[\\\\/]", "");
            return new FileDetail(f.id(), name, f.container(), f.sizeBytes(), f.durationMs(), f.versionLabel(),
                    new VideoDetail(f.videoCodec(), f.width(), f.height(), f.videoBitDepth(), f.hdrFormat(), f.resolutionClass()),
                    s.stream().filter(x -> x.type().equals("AUDIO")).toList(),
                    s.stream().filter(x -> x.type().equals("SUBTITLE")).toList());
        }).toList();
    }

    // ------------------------------------------------------------------ mapping

    private record CardRow(ItemCard card, String sortTitle, String updatedAt) {
    }

    private static final RowMapper<CardRow> CARD_ROW = (ResultSet rs, int n) -> new CardRow(new ItemCard(
            rs.getLong("id"), rs.getString("type"), rs.getString("category"), rs.getString("title"),
            intOrNull(rs, "year"), rs.getString("added_at"), rs.getString("resolution"),
            longOrNull(rs, "duration_ms"), intOrNull(rs, "episode_count"),
            intOrNull(rs, "season_count"), thumbnailUrl(rs.getLong("id")), null, null),
            rs.getString("sort_title"), rs.getString("updated_at"));

    static String thumbnailUrl(long itemId) {
        return "/api/v1/items/" + itemId + "/thumbnail";
    }

    private static String encodeCursor(String key, long id) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((key + "\u0000" + id).getBytes(StandardCharsets.UTF_8));
    }

    private static String[] decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\u0000", 2);
            Long.parseLong(parts[1]);
            return parts;
        } catch (RuntimeException e) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid cursor.");
        }
    }

    private static Integer integer(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    private static Long longValue(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static Integer intOrNull(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return value == null ? null : ((Number) value).intValue();
    }

    private static Long longOrNull(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return value == null ? null : ((Number) value).longValue();
    }
}
