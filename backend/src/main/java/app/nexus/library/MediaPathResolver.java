package app.nexus.library;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.library.internal.MediaFile;
import app.nexus.library.internal.MediaFileRepository;
import app.nexus.library.internal.MediaStream;
import app.nexus.library.internal.MediaStreamRepository;

/**
 * The only way to turn a media-file id into a filesystem path. Resolves symlinks/junctions and {@code ..}, then
 * verifies the result is still inside the file's library folder, so a crafted relative path or a link planted in a
 * media folder can never expose other files on the host (docs/05-security.md §3).
 */
@Component
public class MediaPathResolver {

    private static final Logger log = LoggerFactory.getLogger(MediaPathResolver.class);

    private final MediaFileRepository files;
    private final MediaStreamRepository streams;
    private final Subtitles subtitles;

    MediaPathResolver(MediaFileRepository files, MediaStreamRepository streams, Subtitles subtitles) {
        this.files = files;
        this.streams = streams;
        this.subtitles = subtitles;
    }

    /** Path of a sidecar subtitle file belonging to a media file, with the same containment check. */
    @Transactional(readOnly = true)
    public Path resolveSidecar(long mediaFileId, long streamId) {
        if (streamId < 0) {
            return subtitles.path(mediaFileId, streamId); // added from a player
        }
        MediaStream stream = streams.findById(streamId)
                .filter(s -> s.getMediaFileId() == mediaFileId && s.getExternalRelativePath() != null)
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Subtitle not available."));
        MediaFile file = files.findWithFolder(mediaFileId)
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Subtitle not available."));
        return contained(Path.of(file.getFolder().getPath()), stream.getExternalRelativePath(), mediaFileId);
    }

    private static Path contained(Path folder, String relativePath, long mediaFileId) {
        try {
            Path root = folder.toRealPath();
            Path real = root.resolve(relativePath).toRealPath();
            if (!real.startsWith(root) || !Files.isRegularFile(real)) {
                log.warn("Blocked access outside library folder for media file {}", mediaFileId);
                throw new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Media file not available.");
            }
            return real;
        } catch (IOException e) {
            throw new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Media file not available.");
        }
    }

    @Transactional(readOnly = true)
    public Path resolve(long mediaFileId) {
        MediaFile file = files.findWithFolder(mediaFileId)
                .filter(f -> f.getStatus() == MediaFile.Status.ACTIVE)
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE, "Media file not available."));
        return contained(Path.of(file.getFolder().getPath()), file.getRelativePath(), mediaFileId);
    }
}
