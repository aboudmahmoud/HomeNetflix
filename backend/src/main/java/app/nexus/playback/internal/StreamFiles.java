package app.nexus.playback.internal;

import java.nio.file.Path;

import org.springframework.stereotype.Component;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.library.MediaFiles.StreamView;

/** Resolves the files behind stream URLs, after the session token has been verified. */
@Component
public class StreamFiles {

    private final PlaybackService playback;
    private final TranscodeManager transcoder;
    private final SubtitleService subtitles;

    StreamFiles(PlaybackService playback, TranscodeManager transcoder, SubtitleService subtitles) {
        this.playback = playback;
        this.transcoder = transcoder;
        this.subtitles = subtitles;
    }

    public record Original(Path path, String container) {
    }

    public Original original(String sessionId, String token) {
        PlaybackService.Session s = playback.forStream(sessionId, token);
        return new Original(playback.sourcePath(s), s.file.container());
    }

    public Path hls(String sessionId, String token, int generation, String name) {
        playback.forStream(sessionId, token);
        return transcoder.awaitFile(sessionId, generation, name);
    }

    public Path subtitle(String sessionId, String token, long streamId) {
        PlaybackService.Session s = playback.forStream(sessionId, token);
        StreamView stream = s.streams.stream()
                .filter(st -> st.id() == streamId && st.type().equals("SUBTITLE"))
                .findFirst()
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Subtitle not found."));
        if (!Boolean.TRUE.equals(stream.textSubtitle())) {
            throw new ApiException(ErrorCode.PLAYBACK_UNAVAILABLE, "Picture-based subtitles cannot be shown as text.");
        }
        Path source = stream.external() ? playback.sidecarPath(s, streamId) : playback.sourcePath(s);
        return subtitles.webVtt(s.file.id(), streamId, s.file.sizeBytes(), source, stream.external() ? null : stream.index());
    }
}
