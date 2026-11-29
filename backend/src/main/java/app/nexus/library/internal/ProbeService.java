package app.nexus.library.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.common.ffmpeg.FfmpegLocator;
import app.nexus.common.ffmpeg.ProcessRunner;

/** Runs ffprobe on one file and parses the result. */
@Component
class ProbeService {

    /** Bump to force every file to be re-probed after improving {@link ProbeResult#parse}. */
    static final int PROBE_VERSION = 1;
    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final FfmpegLocator ffmpeg;
    private final JsonMapper json;

    ProbeService(FfmpegLocator ffmpeg, JsonMapper json) {
        this.ffmpeg = ffmpeg;
        this.json = json;
    }

    boolean available() {
        return ffmpeg.ffprobe().isPresent();
    }

    ProbeResult probe(Path file) throws IOException {
        Optional<Path> ffprobe = ffmpeg.ffprobe();
        if (ffprobe.isEmpty()) {
            throw new IOException("ffprobe not available");
        }
        ProcessRunner.Result result = ProcessRunner.run(List.of(ffprobe.get().toString(),
                "-v", "error", "-print_format", "json", "-show_format", "-show_streams", file.toString()), TIMEOUT);
        if (!result.ok() || result.stdout().isBlank()) {
            throw new IOException("ffprobe could not read the file (exit code " + result.exitCode() + ")");
        }
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return ProbeResult.parse(json.readTree(result.stdout()), dot < 0 ? "" : name.substring(dot + 1));
    }
}
