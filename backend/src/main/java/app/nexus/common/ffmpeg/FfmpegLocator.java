package app.nexus.common.ffmpeg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Finds the FFmpeg/FFprobe executables. Order: {@code nexus.ffmpeg.dir} property, the {@code ffmpeg/} folder of the
 * installation, {@code PATH}, then a winget install of Gyan.FFmpeg. The result is cached after the first lookup.
 */
@Component
public class FfmpegLocator {

    private static final Logger log = LoggerFactory.getLogger(FfmpegLocator.class);
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    private final String configuredDir;
    private volatile Optional<Path> binDir;

    FfmpegLocator(@Value("${nexus.ffmpeg.dir:}") String configuredDir) {
        this.configuredDir = configuredDir;
    }

    public Optional<Path> ffprobe() {
        return binDir().map(dir -> dir.resolve(executable("ffprobe")));
    }

    public Optional<Path> ffmpeg() {
        return binDir().map(dir -> dir.resolve(executable("ffmpeg")));
    }

    private Optional<Path> binDir() {
        Optional<Path> dir = binDir;
        if (dir == null) {
            dir = locate();
            binDir = dir;
            dir.ifPresentOrElse(d -> log.info("Using FFmpeg from {}", d),
                    () -> log.warn("FFmpeg/FFprobe not found; media probing and thumbnails are disabled. "
                            + "Install FFmpeg or set nexus.ffmpeg.dir."));
        }
        return dir;
    }

    private Optional<Path> locate() {
        List<Path> candidates = new ArrayList<>();
        if (configuredDir != null && !configuredDir.isBlank()) {
            candidates.add(Path.of(configuredDir));
        }
        candidates.add(Path.of(System.getProperty("user.dir"), "ffmpeg", "bin"));
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            for (String entry : pathEnv.split(java.io.File.pathSeparator)) {
                if (!entry.isBlank()) {
                    try {
                        candidates.add(Path.of(entry.strip()));
                    } catch (RuntimeException ignored) {
                        // malformed PATH entry
                    }
                }
            }
        }
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null) {
            candidates.addAll(wingetBinDirs(Path.of(localAppData, "Microsoft", "WinGet", "Packages")));
        }
        return candidates.stream().filter(FfmpegLocator::hasBoth).findFirst();
    }

    private static List<Path> wingetBinDirs(Path packages) {
        if (!Files.isDirectory(packages)) {
            return List.of();
        }
        try (Stream<Path> dirs = Files.list(packages)) {
            return dirs.filter(p -> p.getFileName().toString().startsWith("Gyan.FFmpeg"))
                    .flatMap(FfmpegLocator::children)
                    .map(p -> p.resolve("bin"))
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static Stream<Path> children(Path dir) {
        try (Stream<Path> list = Files.list(dir)) {
            return list.toList().stream();
        } catch (IOException e) {
            return Stream.empty();
        }
    }

    private static boolean hasBoth(Path dir) {
        return Files.isRegularFile(dir.resolve(executable("ffmpeg"))) && Files.isRegularFile(dir.resolve(executable("ffprobe")));
    }

    private static String executable(String name) {
        return WINDOWS ? name + ".exe" : name;
    }
}
