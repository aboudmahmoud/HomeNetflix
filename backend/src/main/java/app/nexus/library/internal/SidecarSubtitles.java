package app.nexus.library.internal;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds subtitle files next to a video: {@code Movie.srt}, {@code Movie.en.srt}, {@code Movie.en.forced.srt},
 * {@code Movie.eng.sdh.ass}, {@code Movie.English.vtt}.
 */
final class SidecarSubtitles {

    record Sidecar(String relativePath, String codec, String language, boolean forced, boolean hearingImpaired) {
    }

    private static final Map<String, String> CODECS = Map.of("srt", "subrip", "ass", "ass", "ssa", "ssa", "vtt", "webvtt");
    private static final Map<String, String> LANGUAGE_NAMES = Map.ofEntries(
            Map.entry("english", "eng"), Map.entry("french", "fra"), Map.entry("german", "deu"),
            Map.entry("spanish", "spa"), Map.entry("italian", "ita"), Map.entry("japanese", "jpn"),
            Map.entry("arabic", "ara"), Map.entry("portuguese", "por"), Map.entry("russian", "rus"),
            Map.entry("chinese", "zho"), Map.entry("korean", "kor"), Map.entry("dutch", "nld"),
            Map.entry("turkish", "tur"));

    private SidecarSubtitles() {
    }

    static boolean isSubtitleFile(String fileName) {
        return CODECS.containsKey(extension(fileName));
    }

    /**
     * @param video       absolute path of the video file
     * @param folderRoot  library folder root, used to build relative paths
     */
    static List<Sidecar> find(Path video, Path folderRoot) {
        Path dir = video.getParent();
        String videoName = video.getFileName().toString();
        int dot = videoName.lastIndexOf('.');
        String base = (dot > 0 ? videoName.substring(0, dot) : videoName).toLowerCase(Locale.ROOT);
        List<Sidecar> result = new ArrayList<>();
        try (DirectoryStream<Path> siblings = Files.newDirectoryStream(dir)) {
            for (Path sibling : siblings) {
                String name = sibling.getFileName().toString();
                String ext = extension(name);
                String lower = name.toLowerCase(Locale.ROOT);
                if (!CODECS.containsKey(ext) || !lower.startsWith(base + ".") || !Files.isRegularFile(sibling)) {
                    continue;
                }
                // "movie.en.forced.srt" → "en.forced"; "movie.srt" (same name as the video) has nothing in between.
                int middleEnd = lower.length() - ext.length() - 1;
                String middle = middleEnd > base.length() ? lower.substring(base.length() + 1, middleEnd) : "";
                String language = null;
                boolean forced = false;
                boolean sdh = false;
                for (String token : middle.isEmpty() ? new String[0] : middle.split("\\.")) {
                    switch (token) {
                        case "forced", "foreign" -> forced = true;
                        case "sdh", "cc", "hi" -> sdh = true;
                        case "default" -> { }
                        default -> {
                            if (language == null) {
                                language = language(token);
                            }
                        }
                    }
                }
                result.add(new Sidecar(folderRoot.relativize(sibling).toString(), CODECS.get(ext), language, forced, sdh));
            }
        } catch (IOException e) {
            return List.of();
        }
        result.sort((a, b) -> a.relativePath().compareToIgnoreCase(b.relativePath()));
        return result;
    }

    private static String language(String token) {
        if (LANGUAGE_NAMES.containsKey(token)) {
            return LANGUAGE_NAMES.get(token);
        }
        if (token.matches("[a-z]{2,3}")) {
            return ProbeResult.normalizeLanguage(token);
        }
        return null;
    }

    private static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
