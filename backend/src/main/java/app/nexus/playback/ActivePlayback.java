package app.nexus.playback;

import java.time.Instant;
import java.util.List;

/** Read-only view of the playback sessions currently open on this server (used by the server dashboard). */
public interface ActivePlayback {

    List<ActiveStream> activeStreams();

    /**
     * @param method      DIRECT_PLAY, DIRECT_STREAM or TRANSCODE
     * @param transcoding the server is re-encoding video for this stream (the expensive case)
     * @param client      device label, e.g. "Windows app · 192.168.1.20"
     */
    record ActiveStream(String sessionId, String title, String type, String method, boolean transcoding,
                        boolean paused, long positionMs, Long durationMs, String client, Instant startedAt,
                        Instant lastActivity) {
    }
}
