package app.nexus.library;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SubtitleLanguageTests {

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', nullValues = "-", textBlock = """
            Movie.ar.srt                                                     | ara
            Show - Arabic.ass                                                | ara
            عربي.srt                                                         | ara
            Movie.English.sdh.vtt                                            | eng
            Season 1/izombie-season-1_arabic_10058403/iZombie.S01E01.srt     | ara
            Subs/French/Movie.srt                                            | fra
            مسلسلات/Show/Show.S01E01.srt                                      | -
            Star Wars/Movie.srt                                              | -
            """)
    void languageComesFromTheFileNameThenTheNearestFolder(String path, String expected) {
        assertThat(Subtitles.guessLanguage(path)).isEqualTo(expected);
    }
}
