package app.nexus.progress;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.persistence.InstantAttributeConverter;

/**
 * Watch progress rules (docs/04-streaming-and-network.md §A9):
 * <ul>
 *   <li>positions under {@value #MIN_RESUME_MS} ms are not kept as a resume point (no accidental "continue watching");</li>
 *   <li>reaching {@value #PLAYED_THRESHOLD_PERCENT}% marks the title played, counts a play and clears the resume point;</li>
 *   <li>one row per (profile, title), last write wins — so progress follows the profile across devices.</li>
 * </ul>
 */
@Service
public class ProgressService {

    static final long MIN_RESUME_MS = 60_000;
    static final int PLAYED_THRESHOLD_PERCENT = 90;

    private final JdbcClient jdbc;
    private final Clock clock;

    ProgressService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public record Progress(long positionMs, Long durationMs, boolean played, int playCount) {
    }

    @Transactional(readOnly = true)
    public Optional<Progress> get(long userId, long itemId) {
        return jdbc.sql("SELECT position_ms, duration_ms, played, play_count FROM playback_progress WHERE user_id = ? AND media_item_id = ?")
                .params(userId, itemId)
                .query((rs, n) -> new Progress(rs.getLong(1), (Long) (rs.getObject(2) == null ? null : rs.getLong(2)),
                        rs.getInt(3) == 1, rs.getInt(4)))
                .optional();
    }

    /** Resume position for a title, or 0. */
    @Transactional(readOnly = true)
    public long resumePosition(long userId, long itemId) {
        return get(userId, itemId).filter(p -> !p.played()).map(Progress::positionMs).orElse(0L);
    }

    /** Records where playback is. Returns true if this update marked the title as played. */
    @Transactional
    public boolean recordPosition(long userId, long itemId, long positionMs, Long durationMs) {
        Optional<Progress> existing = get(userId, itemId);
        boolean reachedEnd = durationMs != null && durationMs > 0 && positionMs * 100 >= durationMs * PLAYED_THRESHOLD_PERCENT;
        boolean wasPlayed = existing.map(Progress::played).orElse(false);
        boolean nowPlayed;
        long storedPosition;
        int playCount = existing.map(Progress::playCount).orElse(0);
        boolean newlyPlayed = false;
        if (reachedEnd) {
            // Count a play when finishing for the first time, or when finishing a re-watch that had a resume point.
            if (!wasPlayed || existing.map(Progress::positionMs).orElse(0L) > 0) {
                playCount++;
                newlyPlayed = true;
            }
            nowPlayed = true;
            storedPosition = 0;
        } else {
            nowPlayed = wasPlayed;
            storedPosition = positionMs >= MIN_RESUME_MS ? positionMs : existing.map(Progress::positionMs).orElse(0L);
            if (positionMs < MIN_RESUME_MS && existing.isEmpty()) {
                storedPosition = 0;
            }
        }
        String now = now();
        jdbc.sql("""
                        INSERT INTO playback_progress (user_id, media_item_id, position_ms, duration_ms, played, play_count,
                          last_played_at, updated_at)
                        VALUES (:user, :item, :position, :duration, :played, :count, :now, :now)
                        ON CONFLICT (user_id, media_item_id) DO UPDATE SET
                          position_ms = excluded.position_ms, duration_ms = COALESCE(excluded.duration_ms, duration_ms),
                          played = excluded.played, play_count = excluded.play_count,
                          last_played_at = excluded.last_played_at, updated_at = excluded.updated_at""")
                .param("user", userId).param("item", itemId).param("position", storedPosition)
                .param("duration", durationMs).param("played", nowPlayed ? 1 : 0).param("count", playCount)
                .param("now", now)
                .update();
        return newlyPlayed;
    }

    /** Marks a movie or episode — or every episode of a show or season — as watched or unwatched. */
    @Transactional
    public int setPlayed(long userId, long itemId, boolean played) {
        String type = jdbc.sql("SELECT type FROM media_items WHERE id = ?").param(itemId).query(String.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Title not found."));
        List<Long> targets = switch (type) {
            case "SHOW" -> jdbc.sql("SELECT id FROM media_items WHERE show_id = ? AND type = 'EPISODE'").param(itemId).query(Long.class).list();
            case "SEASON" -> jdbc.sql("SELECT id FROM media_items WHERE parent_id = ? AND type = 'EPISODE'").param(itemId).query(Long.class).list();
            default -> List.of(itemId);
        };
        String now = now();
        for (long target : targets) {
            if (played) {
                jdbc.sql("""
                                INSERT INTO playback_progress (user_id, media_item_id, position_ms, played, play_count, last_played_at, updated_at)
                                VALUES (?, ?, 0, 1, 1, ?, ?)
                                ON CONFLICT (user_id, media_item_id) DO UPDATE SET position_ms = 0, played = 1,
                                  play_count = CASE WHEN played = 1 THEN play_count ELSE play_count + 1 END,
                                  last_played_at = excluded.last_played_at, updated_at = excluded.updated_at""")
                        .params(userId, target, now, now).update();
            } else {
                jdbc.sql("UPDATE playback_progress SET played = 0, position_ms = 0, updated_at = ? WHERE user_id = ? AND media_item_id = ?")
                        .params(now, userId, target).update();
            }
        }
        return targets.size();
    }

    @Transactional
    public long historyStart(long userId, long itemId) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO watch_history (user_id, media_item_id, started_at) VALUES (?, ?, ?)")
                .params(userId, itemId, now()).update(keys, "id");
        return keys.getKey().longValue();
    }

    @Transactional
    public void historyEnd(long historyId, long positionMs, boolean completed) {
        jdbc.sql("UPDATE watch_history SET ended_at = ?, end_position_ms = ?, completed = MAX(completed, ?) WHERE id = ?")
                .params(now(), positionMs, completed ? 1 : 0, historyId).update();
    }

    public record HistoryEntry(long id, long itemId, String type, String title, String showTitle, Integer seasonNumber,
                               Integer episodeNumber, String startedAt, String endedAt, Long endPositionMs,
                               boolean completed) {
    }

    @Transactional(readOnly = true)
    public List<HistoryEntry> history(long userId, int limit) {
        return jdbc.sql("""
                        SELECT h.id, h.media_item_id, i.type, i.title, s.title AS show_title, i.season_number, i.episode_number,
                          h.started_at, h.ended_at, h.end_position_ms, h.completed
                        FROM watch_history h JOIN media_items i ON i.id = h.media_item_id
                        LEFT JOIN media_items s ON s.id = i.show_id
                        WHERE h.user_id = ? ORDER BY h.started_at DESC LIMIT ?""")
                .params(userId, limit)
                .query((rs, n) -> new HistoryEntry(rs.getLong("id"), rs.getLong("media_item_id"), rs.getString("type"),
                        rs.getString("title"), rs.getString("show_title"), (Integer) intOrNull(rs.getObject("season_number")),
                        (Integer) intOrNull(rs.getObject("episode_number")), rs.getString("started_at"),
                        rs.getString("ended_at"), rs.getObject("end_position_ms") == null ? null : rs.getLong("end_position_ms"),
                        rs.getInt("completed") == 1))
                .list();
    }

    private static Integer intOrNull(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }

    private String now() {
        return InstantAttributeConverter.format(clock.instant());
    }
}
