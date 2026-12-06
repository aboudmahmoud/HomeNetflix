package app.nexus.playback.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Semaphore;

import org.springframework.stereotype.Component;

import app.nexus.common.config.NexusProperties;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.ffmpeg.FfmpegLocator;
import app.nexus.common.ffmpeg.ProcessRunner;

/**
 * Converts text subtitles (embedded SRT/ASS/mov_text or sidecar files) to WebVTT with FFmpeg and caches the result.
 * Cue times are absolute (relative to the start of the file), whatever position the video stream starts at.
 * Bitmap subtitles (PGS/VobSub) cannot become text; they need burn-in, which is not offered yet.
 */
@Component
class SubtitleService {

    private static final Duration TIMEOUT = Duration.ofMinutes(2);

    private final FfmpegLocator ffmpeg;
    private final Path cacheDir;
    private final Semaphore concurrent = new Semaphore(2);

    SubtitleService(FfmpegLocator ffmpeg, NexusProperties properties) {
        this.ffmpeg = ffmpeg;
        this.cacheDir = properties.resolvedDataDir().resolve("cache").resolve("subtitles");
    }

    /**
     * @param source     the video file (for embedded tracks) or the sidecar subtitle file
     * @param streamIndex ffprobe stream index for embedded tracks, null for a sidecar file
     */
    Path webVtt(long fileId, long streamId, long fileSize, Path source, Integer streamIndex) {
        // "v2": files cached before the text-encoding detection was added are converted again.
        Path cached = cacheDir.resolve("v2-" + fileId + "-" + streamId + "-" + Long.toHexString(fileSize) + ".vtt");
        if (Files.isRegularFile(cached)) {
            return cached;
        }
        Path exe = ffmpeg.ffmpeg().orElseThrow(() -> new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE,
                "FFmpeg is not installed on the server, so subtitles cannot be converted."));
        concurrent.acquireUninterruptibly();
        try {
            if (Files.isRegularFile(cached)) {
                return cached;
            }
            Files.createDirectories(cacheDir);
            Path tmp = cacheDir.resolve(cached.getFileName() + ".tmp");
            List<String> cmd = new java.util.ArrayList<>(List.of(exe.toString(), "-hide_banner", "-loglevel", "error", "-nostdin"));
            String charset = streamIndex == null ? SubtitleCharset.detect(source) : null;
            if (charset != null) {
                cmd.addAll(List.of("-sub_charenc", charset)); // e.g. an Arabic .srt saved as Windows-1256
            }
            cmd.addAll(List.of("-i", source.toString()));
            if (streamIndex != null) {
                cmd.addAll(List.of("-map", "0:" + streamIndex));
            }
            cmd.addAll(List.of("-c:s", "webvtt", "-f", "webvtt", "-y", tmp.toString()));
            ProcessRunner.Result result = ProcessRunner.run(cmd, TIMEOUT);
            if (!result.ok() || !Files.isRegularFile(tmp)) {
                throw new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE, "These subtitles could not be converted.");
            }
            Files.move(tmp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return cached;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE, "These subtitles could not be converted.");
        } finally {
            concurrent.release();
        }
    }
}
