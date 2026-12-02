package app.nexus.library.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SidecarSubtitlesTests {

    @TempDir
    Path root;

    @Test
    void subtitleWithExactlyTheVideoNameIsFound() throws IOException {
        Path season = Files.createDirectories(root.resolve("Log Horizon").resolve("Season 1"));
        Path video = touch(season.resolve("Log Horizon - 02.mkv"));
        touch(season.resolve("Log Horizon - 02.ass"));
        touch(season.resolve("Log Horizon - 03.ass")); // another episode's subtitle

        List<SidecarSubtitles.Sidecar> found = SidecarSubtitles.find(video, root);

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().codec()).isEqualTo("ass");
        assertThat(found.getFirst().language()).isNull();
        assertThat(found.getFirst().relativePath()).endsWith("Log Horizon - 02.ass");
    }

    @Test
    void languageAndFlagsAreReadFromTheMiddleOfTheName() throws IOException {
        Path video = touch(root.resolve("Movie.mkv"));
        touch(root.resolve("Movie.srt"));
        touch(root.resolve("Movie.en.srt"));
        touch(root.resolve("Movie.fr.forced.srt"));
        touch(root.resolve("Movie.English.sdh.vtt"));

        List<SidecarSubtitles.Sidecar> found = SidecarSubtitles.find(video, root);

        assertThat(found).extracting(s -> s.language() + "|" + s.forced() + "|" + s.hearingImpaired())
                .containsExactly("eng|false|false", "eng|false|true", "fra|true|false", "null|false|false");
    }

    private static Path touch(Path file) throws IOException {
        return Files.writeString(file, "");
    }
}
