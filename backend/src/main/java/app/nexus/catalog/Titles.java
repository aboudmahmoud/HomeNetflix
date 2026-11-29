package app.nexus.catalog;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.catalog.internal.CatalogQueries;

/** Catalog facts other modules need (playback): what a title is, and which episode comes next. */
@Service
public class Titles {

    private final CatalogQueries queries;
    private final JdbcClient jdbc;

    Titles(CatalogQueries queries, JdbcClient jdbc) {
        this.queries = queries;
        this.jdbc = jdbc;
    }

    public record TitleInfo(long id, String type, String title, Long showId, String showTitle, Integer seasonNumber,
                            Integer episodeNumber) {
        public String displayTitle() {
            if (!"EPISODE".equals(type) || showTitle == null) {
                return title;
            }
            String code = seasonNumber == null ? "" : (seasonNumber == 0 ? "Special" : "S" + seasonNumber)
                    + (episodeNumber == null ? "" : " E" + episodeNumber);
            return showTitle + " · " + code + " · " + title;
        }
    }

    public record NextEpisode(long id, String title, int seasonNumber, Integer episodeNumber, long resumePositionMs) {
    }

    @Transactional(readOnly = true)
    public Optional<TitleInfo> info(long itemId) {
        return jdbc.sql("""
                        SELECT i.id, i.type, i.title, i.show_id, s.title AS show_title, i.season_number, i.episode_number
                        FROM media_items i LEFT JOIN media_items s ON s.id = i.show_id WHERE i.id = ?""")
                .param(itemId)
                .query((rs, n) -> new TitleInfo(rs.getLong("id"), rs.getString("type"), rs.getString("title"),
                        rs.getObject("show_id") == null ? null : rs.getLong("show_id"), rs.getString("show_title"),
                        rs.getObject("season_number") == null ? null : rs.getInt("season_number"),
                        rs.getObject("episode_number") == null ? null : rs.getInt("episode_number")))
                .optional();
    }

    public Optional<NextEpisode> nextUp(long userId, long showId) {
        return queries.nextUp(userId, showId, true).map(Titles::next);
    }

    public Optional<NextEpisode> episodeAfter(long episodeId, long userId) {
        return queries.episodeAfter(episodeId, userId).map(Titles::next);
    }

    private static NextEpisode next(CatalogQueries.EpisodeRef e) {
        return new NextEpisode(e.id(), e.title(), e.seasonNumber(), e.episodeNumber(), e.positionMs());
    }
}
