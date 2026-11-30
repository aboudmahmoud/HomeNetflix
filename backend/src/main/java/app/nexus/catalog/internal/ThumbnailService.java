package app.nexus.catalog.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Semaphore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import app.nexus.common.config.NexusProperties;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.ffmpeg.FfmpegLocator;
import app.nexus.common.ffmpeg.ProcessRunner;
import app.nexus.library.MediaPathResolver;

/**
 * Frame-grab thumbnails for titles that have no provider artwork yet. One frame is extracted with FFmpeg (input
 * seeking, so only a few MB are read), scaled, and cached as JPEG under {@code <data>/cache/thumbs}. Shows and
 * seasons use their first episode.
 */
@Service
public class ThumbnailService {

    private static final Logger log = LoggerFactory.getLogger(ThumbnailService.class);
    public static final Set<Integer> WIDTHS = Set.of(320, 640, 1280);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final JdbcClient jdbc;
    private final MediaPathResolver paths;
    private final FfmpegLocator ffmpeg;
    private final Path cacheDir;
    private final Semaphore concurrent = new Semaphore(3);

    ThumbnailService(JdbcClient jdbc, MediaPathResolver paths, FfmpegLocator ffmpeg, NexusProperties properties) {
        this.jdbc = jdbc;
        this.paths = paths;
        this.ffmpeg = ffmpeg;
        this.cacheDir = properties.resolvedDataDir().resolve("cache").resolve("thumbs");
    }

    public Path thumbnail(long itemId, int width) {
        if (!WIDTHS.contains(width)) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Width must be one of " + WIDTHS);
        }
        return grab(representativeFile(itemId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No thumbnail available.")), width);
    }

    /** A frame of one particular file (folder view: each file shows its own picture). */
    public Path fileThumbnail(long fileId, int width) {
        if (!WIDTHS.contains(width)) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Width must be one of " + WIDTHS);
        }
        return grab(jdbc.sql("SELECT id, size_bytes, duration_ms FROM media_files WHERE id = ? AND status = 'ACTIVE'")
                .param(fileId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No thumbnail available.")), width);
    }

    private Path grab(Map<String, Object> file, int width) {
        long fileId = ((Number) file.get("id")).longValue();
        long size = ((Number) file.get("size_bytes")).longValue();
        Path cached = cacheDir.resolve(fileId + "-" + Long.toHexString(size) + "-" + width + ".jpg");
        if (Files.isRegularFile(cached)) {
            return cached;
        }
        Path ffmpegExe = ffmpeg.ffmpeg().orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No thumbnail available."));
        Path source = paths.resolve(fileId);
        Number durationMs = (Number) file.get("duration_ms");
        double seconds = durationMs == null ? 5 : Math.min(durationMs.longValue() * 0.15 / 1000.0, 600);

        concurrent.acquireUninterruptibly();
        try {
            if (Files.isRegularFile(cached)) {
                return cached;
            }
            Files.createDirectories(cacheDir);
            Path tmp = cacheDir.resolve(cached.getFileName() + ".tmp.jpg");
            if (!extract(ffmpegExe, source, seconds, width, tmp) && !extract(ffmpegExe, source, 0, width, tmp)) {
                throw new ApiException(ErrorCode.NOT_FOUND, "No thumbnail available.");
            }
            Files.move(tmp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return cached;
        } catch (IOException e) {
            log.warn("Thumbnail extraction failed for file {}: {}", fileId, e.getMessage());
            throw new ApiException(ErrorCode.NOT_FOUND, "No thumbnail available.");
        } finally {
            concurrent.release();
        }
    }

    private static boolean extract(Path ffmpegExe, Path source, double seconds, int width, Path out) throws IOException {
        ProcessRunner.Result result = ProcessRunner.run(List.of(ffmpegExe.toString(), "-hide_banner", "-loglevel", "error",
                "-nostdin", "-ss", String.format(java.util.Locale.ROOT, "%.2f", seconds), "-i", source.toString(),
                "-frames:v", "1", "-vf", "scale=" + width + ":-2", "-q:v", "4", "-y", out.toString()), TIMEOUT);
        return result.ok() && Files.isRegularFile(out) && Files.size(out) > 0;
    }

    private Optional<Map<String, Object>> representativeFile(long itemId) {
        String type = jdbc.sql("SELECT type FROM media_items WHERE id = ?").param(itemId).query(String.class).optional()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Title not found."));
        String episodeFilter = switch (type) {
            case "SHOW" -> "e.show_id = :id";
            case "SEASON" -> "e.parent_id = :id";
            default -> "e.id = :id";
        };
        return jdbc.sql("""
                        SELECT f.id, f.size_bytes, f.duration_ms FROM media_items e
                        JOIN media_files f ON f.media_item_id = e.id AND f.status = 'ACTIVE'
                        WHERE""" + " " + episodeFilter + " " + """
                        ORDER BY CASE WHEN e.season_number = 0 THEN 1 ELSE 0 END, e.season_number,
                          COALESCE(e.episode_number, 100000), f.height DESC LIMIT 1""")
                .param("id", itemId).query().listOfRows().stream().findFirst();
    }
}
