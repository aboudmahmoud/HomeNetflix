package app.nexus.playback.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Text encoding of a subtitle file that is not UTF-8. Many Arabic subtitles are saved as Windows-1256, which
 * FFmpeg would otherwise read as UTF-8 and turn into garbage; other files are taken as Windows-1252 (Latin).
 */
final class SubtitleCharset {

    private static final int SAMPLE = 512 * 1024;

    private SubtitleCharset() {
    }

    /** null when the file is UTF-8 (with or without a byte-order mark) or UTF-16 with a byte-order mark. */
    static String detect(Path file) {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes(SAMPLE);
        } catch (IOException e) {
            return null;
        }
        return detect(bytes, bytes.length == SAMPLE);
    }

    static String detect(byte[] bytes, boolean truncated) {
        if (bytes.length >= 2 && ((bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE)
                || (bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF))) {
            return null; // UTF-16 with BOM: FFmpeg recognises it
        }
        int length = bytes.length;
        if (truncated) {
            while (length > 0 && (bytes[length - 1] & 0xC0) == 0x80) {
                length--; // don't judge a UTF-8 character cut off by the sample
            }
            if (length > 0 && (bytes[length - 1] & 0x80) != 0) {
                length--;
            }
        }
        try {
            StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, length));
            return null;
        } catch (CharacterCodingException e) {
            // not UTF-8: decide between Arabic and Latin Windows code pages below
        }
        int high = 0;
        int arabicLetters = 0;
        for (byte b : bytes) {
            int v = b & 0xFF;
            if (v >= 0x80) {
                high++;
                // Arabic letters in Windows-1256: C1–D6, D8–DF, E1, E3–E6, EC, ED.
                if ((v >= 0xC1 && v <= 0xD6) || (v >= 0xD8 && v <= 0xDF) || v == 0xE1 || (v >= 0xE3 && v <= 0xE6)
                        || v == 0xEC || v == 0xED) {
                    arabicLetters++;
                }
            }
        }
        return high > 0 && arabicLetters * 2 >= high ? "windows-1256" : "windows-1252";
    }
}
