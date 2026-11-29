package app.nexus.playback.web;

import java.nio.file.Path;
import java.util.Locale;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.playback.internal.StreamFiles;

/**
 * Media bytes. Authenticated by the signed token in the path (see StreamTokens), not by the session cookie, so
 * video elements, hls.js and native players can fetch without custom headers. Spring answers Range requests for
 * {@link Resource} bodies with 206 Partial Content, streaming from disk without loading files into memory.
 */
@RestController
@RequestMapping("/api/v1/stream/{sessionId}/{token}")
@Tag(name = "Playback")
class StreamController {

    private static final MediaType HLS_PLAYLIST = MediaType.parseMediaType("application/vnd.apple.mpegurl");
    private static final MediaType MP4 = MediaType.parseMediaType("video/mp4");
    private static final MediaType SEGMENT = MediaType.parseMediaType("video/iso.segment");
    private static final MediaType VTT = MediaType.parseMediaType("text/vtt;charset=UTF-8");

    private final StreamFiles files;

    StreamController(StreamFiles files) {
        this.files = files;
    }

    @GetMapping("/file")
    @Operation(summary = "Direct play: the original file with HTTP Range support")
    ResponseEntity<Resource> original(@PathVariable String sessionId, @PathVariable String token) {
        StreamFiles.Original original = files.original(sessionId, token);
        return ResponseEntity.ok()
                .contentType(contentType(original.container()))
                .cacheControl(CacheControl.noStore())
                .body(new FileSystemResource(original.path()));
    }

    @GetMapping("/g{generation}/{name:[a-z0-9.]+}")
    @Operation(summary = "HLS playlist, init segment and media segments of a stream generation")
    ResponseEntity<Resource> hls(@PathVariable String sessionId, @PathVariable String token,
                                 @PathVariable int generation, @PathVariable String name) {
        Path file = files.hls(sessionId, token, generation, name);
        MediaType type = name.endsWith(".m3u8") ? HLS_PLAYLIST : name.endsWith(".mp4") ? MP4 : SEGMENT;
        return ResponseEntity.ok()
                .contentType(type)
                .cacheControl(name.endsWith(".m3u8") ? CacheControl.noStore() : CacheControl.noCache())
                .body(new FileSystemResource(file));
    }

    @GetMapping("/subtitles/{streamId}.vtt")
    @Operation(summary = "A text subtitle track converted to WebVTT (cue times relative to the start of the file)")
    ResponseEntity<Resource> subtitle(@PathVariable String sessionId, @PathVariable String token,
                                      @PathVariable long streamId) {
        return ResponseEntity.ok()
                .contentType(VTT)
                .body(new FileSystemResource(files.subtitle(sessionId, token, streamId)));
    }

    private static MediaType contentType(String container) {
        return switch (container == null ? "" : container.toLowerCase(Locale.ROOT)) {
            case "mp4" -> MP4;
            case "mov" -> MediaType.parseMediaType("video/quicktime");
            case "webm" -> MediaType.parseMediaType("video/webm");
            case "matroska" -> MediaType.parseMediaType("video/x-matroska");
            case "avi" -> MediaType.parseMediaType("video/x-msvideo");
            case "mpegts" -> MediaType.parseMediaType("video/mp2t");
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }
}
