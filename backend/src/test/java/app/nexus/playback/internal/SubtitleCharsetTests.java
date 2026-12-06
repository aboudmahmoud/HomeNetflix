package app.nexus.playback.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class SubtitleCharsetTests {

    private static final String SRT = "1\r\n00:00:01,000 --> 00:00:03,000\r\n%s\r\n";

    @Test
    void utf8NeedsNoConversion() {
        byte[] bytes = SRT.formatted("مرحبا بكم - Café").getBytes(StandardCharsets.UTF_8);
        assertThat(SubtitleCharset.detect(bytes, false)).isNull();
    }

    @Test
    void arabicWindowsCodePageIsRecognised() {
        byte[] bytes = SRT.formatted("مرحبا بكم في البيت").getBytes(Charset.forName("windows-1256"));
        assertThat(SubtitleCharset.detect(bytes, false)).isEqualTo("windows-1256");
    }

    @Test
    void latinWindowsCodePageIsRecognised() {
        byte[] bytes = SRT.formatted("Ça déjà été très célèbre à l'école").getBytes(Charset.forName("windows-1252"));
        assertThat(SubtitleCharset.detect(bytes, false)).isEqualTo("windows-1252");
    }

    @Test
    void aUtf8CharacterCutByTheSampleIsNotAMistake() {
        byte[] full = "ابتثجحخ".repeat(10).getBytes(StandardCharsets.UTF_8);
        byte[] cut = java.util.Arrays.copyOf(full, full.length - 1);
        assertThat(SubtitleCharset.detect(cut, true)).isNull();
    }
}
