package app.nexus.library;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.config.NexusProperties;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.persistence.InstantAttributeConverter;
import app.nexus.library.MediaFiles.StreamView;
import app.nexus.library.internal.MediaFile;
import app.nexus.library.internal.MediaFileRepository;

/**
 * Subtitles added to a video from a player: a subtitle file that already sits somewhere in the video's library
 * folder (found by {@link #candidates}), or a file uploaded from any device. Uploads are kept under
 * {@code <data>/subtitles}; media folders are never written to. Added subtitles appear as extra external subtitle
 * streams with <em>negative</em> ids, so they never collide with probed streams and survive a re-probe.
 *
 * <p>Only paths inside the video's own library folder can be attached: other devices can look for subtitles in the
 * library, not browse the rest of the disk.
 */
@Service
public class Subtitles {

    public static final long MAX_BYTES = 5L * 1024 * 1024;
    static final int MAX_UPLOADS_PER_VIDEO = 20;
    private static final Map<String, String> CODECS = Map.of("srt", "subrip", "ass", "ass", "ssa", "ssa", "vtt", "webvtt");
    private static final int NEARBY_RESULTS = 60;
    private static final int SEARCH_RESULTS = 100;
    private static final int MAX_VISITED = 60_000;
    private static final Pattern NUMBER = Pattern.compile("(?<![0-9])(\\d{1,4})(?![0-9])");
    private static final Pattern EPISODE = Pattern.compile("(?i)s(\\d{1,2})[ ._-]?e(\\d{1,4})|(?<![0-9a-z])e[p]?(\\d{1,4})(?![0-9])");
    private static final Map<String, String> LANGUAGES = Map.ofEntries(
            Map.entry("ar", "ara"), Map.entry("ara", "ara"), Map.entry("arabic", "ara"), Map.entry("عربي", "ara"),
            Map.entry("en", "eng"), Map.entry("eng", "eng"), Map.entry("english", "eng"),
            Map.entry("fr", "fra"), Map.entry("fra", "fra"), Map.entry("fre", "fra"), Map.entry("french", "fra"),
            Map.entry("de", "deu"), Map.entry("ger", "deu"), Map.entry("deu", "deu"), Map.entry("german", "deu"),
            Map.entry("es", "spa"), Map.entry("spa", "spa"), Map.entry("spanish", "spa"),
            Map.entry("it", "ita"), Map.entry("ita", "ita"), Map.entry("italian", "ita"),
            Map.entry("ja", "jpn"), Map.entry("jpn", "jpn"), Map.entry("japanese", "jpn"),
            Map.entry("tr", "tur"), Map.entry("tur", "tur"), Map.entry("turkish", "tur"),
            Map.entry("ru", "rus"), Map.entry("rus", "rus"), Map.entry("russian", "rus"),
            Map.entry("pt", "por"), Map.entry("por", "por"), Map.entry("portuguese", "por"),
            Map.entry("ko", "kor"), Map.entry("kor", "kor"), Map.entry("korean", "kor"),
            Map.entry("zh", "zho"), Map.entry("chi", "zho"), Map.entry("zho", "zho"), Map.entry("chinese", "zho"));
    private static final Logger log = LoggerFactory.getLogger(Subtitles.class);

    /**
     * A subtitle file found in the library.
     *
     * @param path     relative to the video's library folder: what {@link #attach} takes
     * @param folder   the folder it is in, relative to the library folder ("" for the top)
     * @param nearby   in the video's own folder
     */
    public record Candidate(String path, String name, String folder, long sizeBytes, String language, boolean nearby) {
    }

    private record Target(long fileId, long folderId, Path root, Path video) {
    }

    private final JdbcClient jdbc;
    private final MediaFileRepository files;
    private final Path uploadDir;
    private final Clock clock;

    Subtitles(JdbcClient jdbc, MediaFileRepository files, NexusProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.files = files;
        this.uploadDir = properties.resolvedDataDir().resolve("subtitles");
        this.clock = clock;
    }

    // ------------------------------------------------------------------ finding

    /**
     * Subtitle files in the library that are not attached to this video yet. Without a query: the video's folder
     * and its neighbours, best matches first (same folder, same episode number). With a query: the whole library
     * folder, files whose path contains every word.
     */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(long fileId, String query) {
        Target t = target(fileId);
        Set<String> taken = attachedPaths(t);
        List<String> words = query == null ? List.of()
                : List.of(query.toLowerCase(Locale.ROOT).trim().split("\\s+")).stream().filter(w -> !w.isBlank()).toList();
        Path videoDir = t.video().getParent();
        List<Candidate> found = new ArrayList<>();
        Set<Path> seen = new HashSet<>();
        if (words.isEmpty()) {
            collect(videoDir, 3, t, words, taken, found, seen);
            Path parent = videoDir.getParent();
            if (parent != null && parent.startsWith(t.root())) {
                collect(parent, 2, t, words, taken, found, seen);
            }
        } else {
            collect(t.root(), 10, t, words, taken, found, seen);
        }
        String videoName = t.video().getFileName().toString().toLowerCase(Locale.ROOT);
        Comparator<Candidate> best = Comparator.comparingInt((Candidate c) -> -score(c, videoName, videoDir, t.root()))
                .thenComparing(Candidate::path, String.CASE_INSENSITIVE_ORDER);
        return found.stream().sorted(best).limit(words.isEmpty() ? NEARBY_RESULTS : SEARCH_RESULTS).toList();
    }

    private void collect(Path start, int depth, Target t, List<String> words, Set<String> taken, List<Candidate> out,
                         Set<Path> seen) {
        if (!Files.isDirectory(start)) {
            return;
        }
        Path videoDir = t.video().getParent();
        int[] visited = {0};
        try {
            Files.walkFileTree(start, EnumSet.noneOf(FileVisitOption.class), depth, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (++visited[0] > MAX_VISITED) {
                        return FileVisitResult.TERMINATE;
                    }
                    String name = file.getFileName().toString();
                    if (!attrs.isRegularFile() || !CODECS.containsKey(extension(name)) || attrs.size() > MAX_BYTES
                            || !seen.add(file)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String relative = slashes(t.root().relativize(file).toString());
                    String lower = relative.toLowerCase(Locale.ROOT);
                    if (taken.contains(lower) || !words.stream().allMatch(lower::contains)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String folder = relative.contains("/") ? relative.substring(0, relative.lastIndexOf('/')) : "";
                    out.add(new Candidate(relative, name, folder, attrs.size(), guessLanguage(relative),
                            file.getParent().equals(videoDir)));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    return FileVisitResult.CONTINUE; // unreadable folder: skip it
                }
            });
        } catch (IOException e) {
            log.debug("Subtitle search stopped in {}: {}", start, e.getMessage());
        }
    }

    private static int score(Candidate c, String videoName, Path videoDir, Path root) {
        int score = c.nearby() ? 100 : 0;
        String name = c.name().toLowerCase(Locale.ROOT);
        String videoEpisode = episodeOf(videoName);
        if (videoEpisode != null && videoEpisode.equals(episodeOf(name))) {
            score += 60;
        }
        String base = videoName.contains(".") ? videoName.substring(0, videoName.lastIndexOf('.')) : videoName;
        if (name.startsWith(base)) {
            score += 40;
        }
        for (String token : base.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() > 2 && name.contains(token)) {
                score += 2;
            }
        }
        // Prefer files close to the video in the folder tree.
        Path folder = root.resolve(c.folder());
        score -= Math.max(0, folder.getNameCount() - videoDir.getNameCount());
        return score;
    }

    /** "S01E05" → "1x5"; "Episode 12" / "- 12" style numbering → "12". */
    private static String episodeOf(String name) {
        Matcher m = EPISODE.matcher(name);
        if (m.find()) {
            return m.group(1) != null ? Integer.parseInt(m.group(1)) + "x" + Integer.parseInt(m.group(2))
                    : String.valueOf(Integer.parseInt(m.group(3)));
        }
        String last = null;
        Matcher n = NUMBER.matcher(name.replaceAll("(?i)(1080|720|480|2160)p|x26[45]|h\\.?26[45]|(19|20)\\d{2}", " "));
        while (n.find()) {
            last = String.valueOf(Integer.parseInt(n.group(1)));
        }
        return last;
    }

    // ------------------------------------------------------------------ adding and removing

    /** Attaches a subtitle file from the video's library folder. Returns the new stream id (negative). */
    @Transactional
    public long attach(long fileId, String path, String language) {
        Target t = target(fileId);
        if (path == null || path.isBlank()) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Choose a subtitle file.");
        }
        Path real;
        try {
            real = t.root().resolve(path.replace('\\', '/')).normalize().toRealPath();
        } catch (IOException | RuntimeException e) {
            throw new ApiException(ErrorCode.NOT_FOUND, "That subtitle file was not found.");
        }
        if (!real.startsWith(t.root()) || !Files.isRegularFile(real)) {
            throw new ApiException(ErrorCode.NOT_FOUND, "That subtitle file was not found.");
        }
        String name = real.getFileName().toString();
        String codec = codec(name);
        long size = size(real);
        if (size > MAX_BYTES) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Subtitle files larger than 5 MB are not supported.");
        }
        String relative = slashes(t.root().relativize(real).toString());
        if (attachedPaths(t).contains(relative.toLowerCase(Locale.ROOT))) {
            throw new ApiException(ErrorCode.CONFLICT, "These subtitles are already added to this video.");
        }
        return -insert(fileId, "LIBRARY", t.folderId(), relative, name, codec, language(language, relative));
    }

    /** Stores an uploaded subtitle file for this video. Returns the new stream id (negative). */
    @Transactional
    public long upload(long fileId, String originalName, long size, InputStream content, String language)
            throws IOException {
        target(fileId);
        // Anyone on the network may upload: keep it to a sensible number per video so the disk can't be filled.
        int uploaded = jdbc.sql("SELECT COUNT(*) FROM added_subtitles WHERE media_file_id = ? AND source = 'UPLOAD'")
                .param(fileId).query(Integer.class).single();
        if (uploaded >= MAX_UPLOADS_PER_VIDEO) {
            throw new ApiException(ErrorCode.CONFLICT, "This video already has " + MAX_UPLOADS_PER_VIDEO
                    + " uploaded subtitles. Remove one first.");
        }
        String name = originalName == null ? "" : Path.of(originalName.replace('\\', '/')).getFileName().toString();
        String codec = codec(name);
        if (size > MAX_BYTES) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Subtitle files larger than 5 MB are not supported.");
        }
        String stored = fileId + "/" + UUID.randomUUID() + "." + extension(name);
        Path target = uploadDir.resolve(stored);
        Files.createDirectories(target.getParent());
        Path tmp = target.resolveSibling(target.getFileName() + ".part");
        long written = Files.copy(content, tmp, StandardCopyOption.REPLACE_EXISTING);
        if (written > MAX_BYTES || written == 0) {
            Files.deleteIfExists(tmp);
            throw new ApiException(ErrorCode.BAD_REQUEST, written == 0 ? "The file is empty."
                    : "Subtitle files larger than 5 MB are not supported.");
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        return -insert(fileId, "UPLOAD", null, stored, name, codec, language(language, name));
    }

    /** Removes subtitles that were added to this video (subtitles inside the video or next to it stay). */
    @Transactional
    public void remove(long fileId, long streamId) {
        if (streamId >= 0) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Only subtitles added from the player can be removed.");
        }
        var row = jdbc.sql("SELECT source, relative_path FROM added_subtitles WHERE id = ? AND media_file_id = ?")
                .params(-streamId, fileId).query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)}).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Subtitle not found."));
        jdbc.sql("DELETE FROM added_subtitles WHERE id = ?").param(-streamId).update();
        if (row[0].equals("UPLOAD")) {
            try {
                Files.deleteIfExists(uploadDir.resolve(row[1]).normalize());
            } catch (IOException e) {
                log.warn("Could not delete uploaded subtitle {}: {}", row[1], e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ reading (MediaFiles, MediaPathResolver)

    /** Added subtitles as stream views, by media file. */
    Map<Long, List<StreamView>> streams(Collection<Long> fileIds) {
        Map<Long, List<StreamView>> result = new LinkedHashMap<>();
        if (fileIds.isEmpty()) {
            return result;
        }
        jdbc.sql("SELECT id, media_file_id, file_name, codec, language FROM added_subtitles WHERE media_file_id IN (:ids) ORDER BY id")
                .param("ids", fileIds)
                .query((rs, n) -> {
                    result.computeIfAbsent(rs.getLong("media_file_id"), k -> new ArrayList<>()).add(new StreamView(
                            -rs.getLong("id"), "SUBTITLE", null, rs.getString("codec"), rs.getString("language"),
                            rs.getString("file_name"), null, null, false, false, false, true, true));
                    return null;
                }).list();
        return result;
    }

    /** The file behind an added subtitle stream (negative id), checked to stay inside its folder. */
    Path path(long fileId, long streamId) {
        var row = jdbc.sql("""
                        SELECT a.source, a.relative_path, d.path AS folder FROM added_subtitles a
                        LEFT JOIN library_folders d ON d.id = a.library_folder_id
                        WHERE a.id = ? AND a.media_file_id = ?""")
                .params(-streamId, fileId)
                .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Subtitle not available."));
        Path base = row[0].equals("UPLOAD") ? uploadDir : Path.of(row[2]);
        try {
            Path root = base.toRealPath();
            Path real = root.resolve(row[1]).toRealPath();
            if (!real.startsWith(root) || !Files.isRegularFile(real)) {
                throw new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Subtitle not available.");
            }
            return real;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Subtitle not available.");
        }
    }

    // ------------------------------------------------------------------ helpers

    private Target target(long fileId) {
        MediaFile f = files.findWithFolder(fileId)
                .filter(x -> x.getStatus() == MediaFile.Status.ACTIVE)
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "This video is not available."));
        try {
            Path root = Path.of(f.getFolder().getPath()).toRealPath();
            return new Target(fileId, f.getFolder().getId(), root, root.resolve(f.getRelativePath()));
        } catch (IOException e) {
            throw new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "The video's folder is not available right now.");
        }
    }

    /** Library-relative paths (lower case) of subtitles already on this video: sidecars and added ones. */
    private Set<String> attachedPaths(Target t) {
        Set<String> taken = new HashSet<>();
        jdbc.sql("SELECT external_relative_path FROM media_streams WHERE media_file_id = ? AND external_relative_path IS NOT NULL")
                .param(t.fileId()).query(String.class).list()
                .forEach(p -> taken.add(slashes(p).toLowerCase(Locale.ROOT)));
        jdbc.sql("SELECT relative_path FROM added_subtitles WHERE media_file_id = ? AND source = 'LIBRARY'")
                .param(t.fileId()).query(String.class).list()
                .forEach(p -> taken.add(slashes(p).toLowerCase(Locale.ROOT)));
        return taken;
    }

    private long insert(long fileId, String source, Long folderId, String relativePath, String name, String codec,
                        String language) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO added_subtitles (media_file_id, source, library_folder_id, relative_path, file_name, codec, language, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
                .params(fileId, source, folderId, relativePath, name, codec, language,
                        InstantAttributeConverter.format(clock.instant()))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    private static String codec(String name) {
        String codec = CODECS.get(extension(name));
        if (codec == null) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Choose a subtitle file: .srt, .ass, .ssa or .vtt.");
        }
        return codec;
    }

    private static String language(String chosen, String fileName) {
        if (chosen != null && !chosen.isBlank()) {
            String c = chosen.trim().toLowerCase(Locale.ROOT);
            return LANGUAGES.getOrDefault(c, c.matches("[a-z]{3}") ? c : null);
        }
        return guessLanguage(fileName);
    }

    /**
     * Language from words in the file name ("Movie.ar.srt", "Show - Arabic.ass", "عربي.srt"), else from the nearest
     * folder that names one ("Season 1/izombie_arabic_subs/…").
     */
    static String guessLanguage(String path) {
        String[] segments = path.split("[\\\\/]");
        String fileName = segments[segments.length - 1];
        String base = fileName.contains(".") ? fileName.substring(0, fileName.lastIndexOf('.')) : fileName;
        for (int s = segments.length - 1; s >= 0; s--) {
            String[] tokens = (s == segments.length - 1 ? base : segments[s]).toLowerCase(Locale.ROOT).split("[^\\p{L}]+");
            for (int i = tokens.length - 1; i >= 0; i--) {
                String lang = LANGUAGES.get(tokens[i]);
                if (lang != null) {
                    return lang;
                }
            }
            if (s == segments.length - 1
                    && base.codePoints().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.ARABIC)) {
                return "ara"; // Arabic letters in the file name itself
            }
        }
        return null;
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new ApiException(ErrorCode.NOT_FOUND, "That subtitle file was not found.");
        }
    }

    static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String slashes(String path) {
        return path.replace('\\', '/');
    }
}
