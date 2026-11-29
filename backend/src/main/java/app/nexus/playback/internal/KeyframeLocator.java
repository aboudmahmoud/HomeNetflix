package app.nexus.playback.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import app.nexus.common.ffmpeg.FfmpegLocator;
import app.nexus.common.ffmpeg.ProcessRunner;

/**
 * When video is copied (not re-encoded), a stream can only start on a keyframe. FFmpeg's input seek silently snaps
 * back to the keyframe before the requested time, so the player must be told the real start or its clock (and the
 * subtitles) would run ahead by up to a GOP. This finds that keyframe by reading only a small window of the file.
 */
@Component
class KeyframeLocator {

    private static final Logger log = LoggerFactory.getLogger(KeyframeLocator.class);
    private static final double WINDOW_SECONDS = 30;

    private final FfmpegLocator ffmpeg;

    KeyframeLocator(FfmpegLocator ffmpeg) {
        this.ffmpeg = ffmpeg;
    }

    /** Time (seconds) of the last video keyframe at or before {@code seconds}; 0 if none is found. */
    double keyframeAtOrBefore(Path file, double seconds) {
        if (seconds <= 0) {
            return 0;
        }
        Optional<Path> ffprobe = ffmpeg.ffprobe();
        if (ffprobe.isEmpty()) {
            return seconds;
        }
        String interval = String.format(Locale.ROOT, "%.3f%%%.3f", Math.max(0, seconds - WINDOW_SECONDS), seconds + 0.05);
        try {
            ProcessRunner.Result result = ProcessRunner.run(List.of(ffprobe.get().toString(), "-v", "error",
                    "-select_streams", "v:0", "-skip_frame", "nokey", "-read_intervals", interval,
                    "-show_entries", "frame=best_effort_timestamp_time", "-of", "csv=p=0", file.toString()),
                    Duration.ofSeconds(20));
            double best = -1;
            for (String line : result.stdout().split("\\R")) {
                String value = line.strip().replace(",", "");
                if (value.isEmpty() || value.equals("N/A")) {
                    continue;
                }
                try {
                    double t = Double.parseDouble(value);
                    if (t <= seconds + 0.001 && t > best) {
                        best = t;
                    }
                } catch (NumberFormatException ignored) {
                    // not a timestamp line
                }
            }
            return best >= 0 ? best : 0;
        } catch (IOException e) {
            log.warn("Keyframe lookup failed for {}: {}", file.getFileName(), e.getMessage());
            return seconds;
        }
    }
}
