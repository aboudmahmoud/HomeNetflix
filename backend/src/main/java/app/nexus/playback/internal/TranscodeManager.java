package app.nexus.playback.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import app.nexus.common.config.NexusProperties;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.ffmpeg.FfmpegLocator;
import app.nexus.playback.internal.DecisionEngine.Decision;
import app.nexus.system.SettingsService;

/**
 * Owns every FFmpeg process that produces HLS (direct stream = remux, transcode = re-encode).
 *
 * <p>Each (session, generation) gets its own directory with an EVENT playlist that grows as FFmpeg works. Seeking
 * outside what has been produced, or changing audio track/quality, starts a new generation at the new position and
 * kills the old process, so the host never encodes more than one stream per session. Concurrent transcodes are capped
 * ({@value #TRANSCODE_LIMIT_KEY}); idle sessions are reaped by {@link PlaybackService}.
 */
@Component
class TranscodeManager {

    private static final Logger log = LoggerFactory.getLogger(TranscodeManager.class);

    static final String TRANSCODE_LIMIT_KEY = "transcoding.maxConcurrent";
    static final int DEFAULT_TRANSCODE_LIMIT = 2;
    static final int MAX_REMUX_JOBS = 8;
    static final int SEGMENT_SECONDS = 4;
    private static final Duration WAIT_FOR_FILE = Duration.ofSeconds(45);
    private static final Pattern HLS_FILE = Pattern.compile("index\\.m3u8|init\\.mp4|seg\\d{5}\\.m4s");

    private final FfmpegLocator ffmpeg;
    private final SettingsService settings;
    private final Path root;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();

    record Job(String sessionId, int generation, Path dir, Process process, boolean transcoding, Instant startedAt) {
        String key() {
            return sessionId + "/" + generation;
        }
    }

    TranscodeManager(FfmpegLocator ffmpeg, SettingsService settings, NexusProperties properties) {
        this.ffmpeg = ffmpeg;
        this.settings = settings;
        this.root = properties.resolvedDataDir().resolve("cache").resolve("transcode");
    }

    /** Segments from a previous run are useless (their sessions are gone): start clean. */
    @EventListener(ApplicationReadyEvent.class)
    void clearLeftovers() {
        deleteRecursively(root);
    }

    @PreDestroy
    void stopAll() {
        jobs.values().forEach(job -> job.process().destroyForcibly());
        jobs.clear();
    }

    /**
     * Starts FFmpeg for a session generation. Any previous generation of the session is stopped first.
     *
     * @param startSeconds where in the source the stream starts (the client adds it to the player's clock)
     */
    synchronized Job start(String sessionId, int generation, Path source, Decision decision, double startSeconds) {
        stop(sessionId);
        Path ffmpegExe = ffmpeg.ffmpeg().orElseThrow(() -> new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE,
                "FFmpeg is not installed on the server, so this file cannot be converted for this device."));
        boolean transcoding = !decision.copyVideo();
        long running = jobs.values().stream().filter(j -> j.transcoding() == transcoding && j.process().isAlive()).count();
        int limit = transcoding ? transcodeLimit() : MAX_REMUX_JOBS;
        if (running >= limit) {
            throw new ApiException(ErrorCode.PLAYBACK_TRANSCODE_LIMIT, transcoding
                    ? "The server is already converting " + running + " video(s), its limit. Try again when one finishes."
                    : "Too many streams are being prepared right now. Try again in a moment.");
        }
        Path dir = root.resolve(sessionId).resolve("g" + generation);
        try {
            deleteRecursively(dir);
            Files.createDirectories(dir);
            // Run inside the job directory with relative output names: FFmpeg writes the fMP4 init segment relative
            // to its working directory, not next to the playlist.
            Process process = new ProcessBuilder(command(ffmpegExe, source, decision, startSeconds))
                    .directory(dir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(dir.resolve("ffmpeg.log").toFile())
                    .redirectInput(ProcessBuilder.Redirect.from(new java.io.File(isWindows() ? "NUL" : "/dev/null")))
                    .start();
            Job job = new Job(sessionId, generation, dir, process, transcoding, Instant.now());
            jobs.put(sessionId, job);
            log.info("Started {} for session {} gen {} at {}s (pid {})", transcoding ? "transcode" : "remux",
                    sessionId, generation, String.format(Locale.ROOT, "%.1f", startSeconds), process.pid());
            return job;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE, "Could not start FFmpeg: " + e.getMessage());
        }
    }

    synchronized void stop(String sessionId) {
        Job job = jobs.remove(sessionId);
        if (job != null) {
            job.process().destroyForcibly();
            try {
                job.process().waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            deleteRecursively(root.resolve(sessionId));
        }
    }

    int activeTranscodes() {
        return (int) jobs.values().stream().filter(j -> j.transcoding() && j.process().isAlive()).count();
    }

    /**
     * Returns a produced HLS file, waiting while FFmpeg is still writing it. The playlist only appears once the first
     * segment is complete; segments are written under a temporary name and renamed, so a visible file is complete.
     */
    Path awaitFile(String sessionId, int generation, String name) {
        if (!HLS_FILE.matcher(name).matches()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Not found.");
        }
        Job job = jobs.get(sessionId);
        if (job == null || job.generation() != generation) {
            throw new ApiException(ErrorCode.NOT_FOUND, "This stream has ended. Reload the player.");
        }
        Path file = job.dir().resolve(name);
        Instant deadline = Instant.now().plus(WAIT_FOR_FILE);
        while (Instant.now().isBefore(deadline)) {
            if (Files.isRegularFile(file)) {
                return file;
            }
            if (!job.process().isAlive()) {
                if (Files.isRegularFile(file)) {
                    return file;
                }
                if (job.process().exitValue() != 0) {
                    log.warn("FFmpeg failed for session {}: {}", sessionId, logTail(job.dir()));
                    throw new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE, "The server could not convert this file.");
                }
                throw new ApiException(ErrorCode.NOT_FOUND, "Not found.");
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE, "The server is still preparing this stream.");
    }

    private int transcodeLimit() {
        try {
            return Math.max(1, settings.get(TRANSCODE_LIMIT_KEY, Integer.class).orElse(DEFAULT_TRANSCODE_LIMIT));
        } catch (RuntimeException e) {
            return DEFAULT_TRANSCODE_LIMIT;
        }
    }

    static List<String> command(Path ffmpegExe, Path source, Decision decision, double startSeconds) {
        List<String> cmd = new ArrayList<>(List.of(ffmpegExe.toString(), "-hide_banner", "-nostdin", "-loglevel", "error"));
        if (startSeconds > 0) {
            cmd.addAll(List.of("-ss", String.format(Locale.ROOT, "%.3f", startSeconds)));
        }
        cmd.addAll(List.of("-i", source.toString(), "-map", "0:v:0"));
        if (decision.audio() != null) {
            cmd.addAll(List.of("-map", "0:" + decision.audio().index()));
        }
        if (decision.copyVideo()) {
            cmd.addAll(List.of("-c:v", "copy"));
            if ("hevc".equalsIgnoreCase(decision.videoCodec())) {
                // Safari and Chrome only play HEVC in MP4 when it is tagged hvc1 (FFmpeg defaults to hev1).
                cmd.addAll(List.of("-tag:v", "hvc1"));
            }
        } else {
            int height = decision.targetHeight() == null ? DecisionEngine.MAX_TRANSCODE_HEIGHT : decision.targetHeight();
            long bitrate = decision.targetBitrate() == null ? 10_000_000L : decision.targetBitrate();
            cmd.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-profile:v", "high",
                    "-pix_fmt", "yuv420p", "-vf", "scale=-2:'min(" + height + ",ih)'",
                    "-maxrate", String.valueOf(bitrate), "-bufsize", String.valueOf(bitrate * 2),
                    "-force_key_frames", "expr:gte(t,n_forced*" + SEGMENT_SECONDS + ")", "-sc_threshold", "0"));
        }
        if (decision.audio() != null) {
            if (decision.copyAudio()) {
                cmd.addAll(List.of("-c:a", "copy"));
            } else {
                cmd.addAll(List.of("-c:a", "aac", "-ac", "2", "-b:a", "192k"));
            }
        }
        cmd.addAll(List.of("-sn", "-dn", "-max_muxing_queue_size", "4096",
                "-f", "hls", "-hls_time", String.valueOf(SEGMENT_SECONDS), "-hls_list_size", "0",
                "-hls_playlist_type", "event", "-hls_segment_type", "fmp4", "-hls_fmp4_init_filename", "init.mp4",
                "-hls_flags", "independent_segments+temp_file",
                "-hls_segment_filename", "seg%05d.m4s", "index.m3u8"));
        return cmd;
    }

    private static String logTail(Path dir) {
        try {
            List<String> lines = Files.readAllLines(dir.resolve("ffmpeg.log"));
            return String.join(" | ", lines.subList(Math.max(0, lines.size() - 5), lines.size()));
        } catch (IOException e) {
            return "(no log)";
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void deleteRecursively(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // a file still held by a dying ffmpeg; the next cleanup removes it
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }
}
