package app.nexus.metadata;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import app.nexus.metadata.MediaNameParser.Hint;

class MediaNameParserTests {

    private final MediaNameParser parser = new MediaNameParser();

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Inception (2010)/Inception (2010) 2160p.mkv                         | Inception             | 2010
            The.Matrix.1999.1080p.BluRay.x264-GRP.mkv                           | The Matrix            | 1999
            The.Fixture.Returns.2021.1080p.BluRay.x265-NEXUS.mkv                | The Fixture Returns   | 2021
            Fixture Classic (1999).avi                                          | Fixture Classic       | 1999
            2001 A Space Odyssey (1968).mkv                                     | 2001 A Space Odyssey  | 1968
            Blade Runner 2049 (2017)/Blade.Runner.2049.2017.2160p.UHD.mkv       | Blade Runner 2049     | 2017
            Spirited Away.mp4                                                   | Spirited Away         | -
            Some Movie (2015)/movie.file.mkv                                    | Some Movie            | 2015
            Up.2009.720p.WEB-DL.H.264.mp4                                       | Up                    | 2009
            [Group] Akira (1988) [BD 1080p].mkv                                 | Akira                 | 1988
            Fixture UHD (2022)/Fixture UHD (2022).mkv                           | Fixture UHD           | 2022
            Some.Show.Name.WEB-DL.1080p.mkv                                     | Some Show Name        | -
            """)
    void movies(String path, String title, Integer year) {
        ParsedMedia parsed = parser.parse(path, Hint.MOVIE);
        assertThat(parsed.kind()).isEqualTo(ParsedMedia.Kind.MOVIE);
        assertThat(parsed.title()).isEqualTo(title);
        assertThat(parsed.year()).isEqualTo(year);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Breaking Bad/Season 02/Breaking.Bad.S02E05.mkv                      | Breaking Bad  | 2  | 5   | -  | -
            Breaking.Bad.S02E05.720p.HDTV.mkv                                   | Breaking Bad  | 2  | 5   | -  | -
            Fixture Show/Season 01/Fixture.Show.S01E03-E04.mkv                  | Fixture Show  | 1  | 3   | 4  | -
            Show/Show.S01E01E02.mkv                                             | Show          | 1  | 1   | 2  | -
            Friends/Friends 3x14.avi                                            | Friends       | 3  | 14  | -  | -
            Fixture Show/Season 00/Fixture.Show.S00E01.mkv                      | Fixture Show  | 0  | 1   | -  | -
            Lost (2004)/Season 1/05 - White Rabbit.mp4                          | Lost          | 1  | 5   | -  | -
            The Office/Specials/The.Office.S00E02.mkv                           | The Office    | 0  | 2   | -  | -
            """)
    void episodes(String path, String show, int season, int episode, Integer end, Integer absolute) {
        ParsedMedia parsed = parser.parse(path, Hint.EPISODE);
        assertThat(parsed.kind()).isEqualTo(ParsedMedia.Kind.EPISODE);
        assertThat(parsed.title()).isEqualTo(show);
        assertThat(parsed.season()).isEqualTo(season);
        assertThat(parsed.episode()).isEqualTo(episode);
        assertThat(parsed.episodeEnd()).isEqualTo(end);
        assertThat(parsed.absoluteEpisode()).isEqualTo(absolute);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            Fixture Anime/[NexusSubs] Fixture Anime - 01 (1080p) [ABCD1234].mkv | Fixture Anime   | 1 | 1
            [SubsPlease] Frieren - 12 (1080p) [ABCD1234].mkv                    | Frieren         | 1 | 12
            [Group] Attack on Titan S2 - 05 [720p].mkv                          | Attack on Titan | 2 | 5
            One Piece/[Fansub] One Piece - 1071 [1080p].mkv                     | One Piece       | 1 | 1071
            7 Seeds/(2019) 7 Seeds/[Mo7tas] 7 Seeds - S01E03 [BD 1080p] [NetFlix].mkv | 7 Seeds  | 1 | 3
            Ben 10/(2005 - 2008) Ben 10/(2005) Ben 10/Ben 10 - 07.mkv           | Ben 10          | 1 | 7
            [ Adventure Time ] [ S01 ] [ Arabic] [ H264 ] ]/Adventure Time - 04.mp4 | Adventure Time | 1 | 4
            """)
    void anime(String path, String show, int season, int episode) {
        ParsedMedia parsed = parser.parse(path, Hint.ANIME);
        assertThat(parsed.kind()).isEqualTo(ParsedMedia.Kind.EPISODE);
        assertThat(parsed.title()).isEqualTo(show);
        assertThat(parsed.season()).isEqualTo(season);
        assertThat(parsed.episode()).isEqualTo(episode);
    }

    @org.junit.jupiter.api.Test
    void seasonNamedByTheEpisodesFolder() {
        // Files directly in a library folder called "Solo Leveling_S2".
        ParsedMedia loose = parser.parse("Solo Leveling - 03.mkv", Hint.ANIME, "Solo Leveling_S2");
        assertThat(loose.title()).isEqualTo("Solo Leveling");
        assertThat(loose.season()).isEqualTo(2);
        assertThat(loose.episode()).isEqualTo(3);
        assertThat(parser.parse("Solo Leveling - 03.mkv", Hint.ANIME, "Solo Leveling_S1").season()).isEqualTo(1);
        // The same in a sub-folder, and "2nd Season".
        assertThat(parser.parse("Solo Leveling Season 2/Solo Leveling - 03.mkv", Hint.ANIME).season()).isEqualTo(2);
        assertThat(parser.parse("Mushishi 2nd Season/Mushishi - 05.mkv", Hint.ANIME).season()).isEqualTo(2);
        // A range, or no season, names no single season.
        assertThat(parser.parse("Re Zero S01-S03/Re Zero - 05.mkv", Hint.ANIME).season()).isEqualTo(1);
        assertThat(parser.parse("Naruto - 05.mkv", Hint.ANIME, "anime").season()).isEqualTo(1);
        // A season in the file name still wins over the folder.
        assertThat(parser.parse("Show - 05.mkv", Hint.ANIME, "Show S1").season()).isEqualTo(1);
        assertThat(parser.parse("Show S3 - 05.mkv", Hint.ANIME, "Show S1").season()).isEqualTo(3);
    }

    @org.junit.jupiter.api.Test
    void bracketedYearInFrontIsTheYearNotTheEndOfTheName() {
        ParsedMedia parsed = parser.parse("Ben 10/(2016) Ben 10/Ben 10 - 07.mkv", Hint.ANIME);
        assertThat(parsed.title()).isEqualTo("Ben 10");
        assertThat(parsed.year()).isEqualTo(2016);
    }

    @org.junit.jupiter.api.Test
    void dateBasedEpisode() {
        ParsedMedia parsed = parser.parse("Fixture Daily/Fixture.Daily.2024.03.15.mp4", Hint.EPISODE);
        assertThat(parsed.title()).isEqualTo("Fixture Daily");
        assertThat(parsed.season()).isEqualTo(2024);
        assertThat(parsed.episode()).isEqualTo(315);
        assertThat(parsed.airDate()).isEqualTo(LocalDate.of(2024, 3, 15));
    }

    @org.junit.jupiter.api.Test
    void mixedLibraryDecidesByPattern() {
        assertThat(parser.parse("Dark/Season 1/Dark.S01E01.mkv", Hint.ANY).kind()).isEqualTo(ParsedMedia.Kind.EPISODE);
        assertThat(parser.parse("Movies/Heat (1995).mkv", Hint.ANY).kind()).isEqualTo(ParsedMedia.Kind.MOVIE);
    }

    @org.junit.jupiter.api.Test
    void editionsAreVersionLabels() {
        assertThat(parser.parse("Blade Runner (1982) {edition-Final Cut}.mkv", Hint.MOVIE).edition()).isEqualTo("Final Cut");
        ParsedMedia cut = parser.parse("Aliens.1986.Directors.Cut.1080p.mkv", Hint.MOVIE);
        assertThat(cut.title()).isEqualTo("Aliens");
        assertThat(cut.edition()).isEqualTo("Directors Cut");
    }

    @org.junit.jupiter.api.Test
    void sortTitleDropsLeadingArticle() {
        assertThat(MediaNameParser.sortTitle("The Matrix")).isEqualTo("matrix");
        assertThat(MediaNameParser.sortTitle("A Quiet Place")).isEqualTo("quiet place");
        assertThat(MediaNameParser.sortTitle("Up")).isEqualTo("up");
    }
}
