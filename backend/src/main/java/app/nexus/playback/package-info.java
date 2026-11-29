/**
 * Playback module: the decision engine (direct play / direct stream / transcode), playback sessions, signed stream
 * URLs, the FFmpeg HLS manager, and the stream endpoints (file with Range, HLS segments, WebVTT subtitles).
 * Watch progress is written through the progress module. Design: docs/04-streaming-and-network.md.
 */
@ApplicationModule(displayName = "Playback")
package app.nexus.playback;

import org.springframework.modulith.ApplicationModule;
