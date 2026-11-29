package app.nexus.metadata;

import java.time.LocalDate;

/**
 * What a file path says about its content.
 *
 * @param title           movie title, or the show name for episodes
 * @param season          season number (0 = specials; the year for date-based episodes)
 * @param episode         episode number within the season ({@code MMDD} for date-based episodes)
 * @param episodeEnd      last episode of a multi-episode file (S01E01-E02), else null
 * @param absoluteEpisode absolute episode number (anime fansub naming), else null
 * @param edition         version label such as "Director's Cut", else null
 */
public record ParsedMedia(
        Kind kind,
        String title,
        Integer year,
        Integer season,
        Integer episode,
        Integer episodeEnd,
        Integer absoluteEpisode,
        String episodeTitle,
        LocalDate airDate,
        String edition) {

    public enum Kind { MOVIE, EPISODE }

    public boolean isSpecial() {
        return kind == Kind.EPISODE && season != null && season == 0;
    }
}
