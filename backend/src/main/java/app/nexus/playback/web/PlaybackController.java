package app.nexus.playback.web;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.common.web.ClientAddress;
import app.nexus.identity.Viewer;
import app.nexus.playback.internal.DecisionEngine.DeviceProfile;
import app.nexus.playback.internal.PlaybackService;
import app.nexus.playback.internal.PlaybackService.SessionView;

@RestController
@RequestMapping(path = "/api/v1/playback/sessions", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Playback", description = "Start, steer and stop playback; the server decides how the file is delivered")
class PlaybackController {

    private final PlaybackService playback;

    PlaybackController(PlaybackService playback) {
        this.playback = playback;
    }

    @Schema(description = "What the client can decode. Codec names as ffprobe reports them (h264, hevc, av1, vp9, aac, "
            + "ac3, eac3, opus, mp3...), containers mp4, webm, matroska, mov; protocols http and/or hls. "
            + "selectsAudioTrack: the player switches audio tracks inside a file itself (native players). "
            + "highBitDepthH264: the player decodes 10-bit H.264.")
    record DeviceProfileRequest(List<String> containers, List<String> videoCodecs, List<String> audioCodecs,
                                List<String> protocols, Integer maxHeight, Boolean selectsAudioTrack,
                                Boolean highBitDepthH264) {
        DeviceProfile toProfile() {
            return new DeviceProfile(containers, videoCodecs, audioCodecs, protocols, maxHeight,
                    Boolean.TRUE.equals(selectsAudioTrack), Boolean.TRUE.equals(highBitDepthH264));
        }
    }

    @Schema(description = "mediaItemId may be a movie, an episode, or a show (plays its next-up episode). "
            + "startPositionMs null = resume from saved progress. maxBitrate null/0 = original quality.")
    record StartRequest(@NotNull Long mediaItemId, Long mediaFileId, @PositiveOrZero Long startPositionMs,
                        Integer audioStreamIndex, @PositiveOrZero Long maxBitrate,
                        @NotNull @Valid DeviceProfileRequest deviceProfile) {
    }

    @Schema(description = "Restart the stream at positionMs with optional new audio track or quality "
            + "(null = unchanged; maxBitrate 0 = original).")
    record UpdateRequest(@NotNull @PositiveOrZero Long positionMs, Integer audioStreamIndex,
                         @PositiveOrZero Long maxBitrate) {
    }

    record HeartbeatRequest(@NotNull @PositiveOrZero Long positionMs, boolean paused) {
    }

    record StopRequest(@NotNull @PositiveOrZero Long positionMs) {
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start playback: returns the decision, the stream URL, tracks, qualities and the next episode")
    SessionView start(Viewer principal, @Valid @RequestBody StartRequest body, HttpServletRequest request) {
        SessionView view = playback.start(principal, body.mediaItemId(), body.mediaFileId(), body.startPositionMs(),
                body.audioStreamIndex(), body.maxBitrate(), body.deviceProfile().toProfile());
        playback.describeClient(view.sessionId(), clientLabel(request));
        return view;
    }

    /** "Windows app · 192.168.1.20": the app guessed from the User-Agent, plus the peer address. */
    static String clientLabel(HttpServletRequest request) {
        String ua = request.getHeader("User-Agent");
        String app;
        if (ua == null) {
            app = "Unknown device";
        } else if (ua.startsWith("NexusDesktop")) {
            app = "Windows app";
        } else if (ua.startsWith("NexusAndroid")) {
            app = "Android app";
        } else if (ua.contains("Edg/")) {
            app = "Edge";
        } else if (ua.contains("Firefox/")) {
            app = "Firefox";
        } else if (ua.contains("Chrome/")) {
            app = ua.contains("Android") ? "Chrome on Android" : "Chrome";
        } else if (ua.contains("Safari/")) {
            app = ua.contains("iPhone") || ua.contains("iPad") ? "Safari on iOS" : "Safari";
        } else {
            app = "Browser";
        }
        String address = ClientAddress.of(request);
        return ClientAddress.isLoopback(address) ? app + " · this PC" : app + " · " + address;
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Seek outside the produced range, or change audio track or quality (restarts the stream)")
    SessionView update(Viewer principal, @PathVariable String id,
                       @Valid @RequestBody UpdateRequest body) {
        return playback.update(principal, id, body.positionMs(), body.audioStreamIndex(), body.maxBitrate());
    }

    @PostMapping("/{id}/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Report the position every ~10 s and on pause; saves progress and keeps the stream alive")
    void heartbeat(Viewer principal, @PathVariable String id,
                   @Valid @RequestBody HeartbeatRequest body) {
        playback.heartbeat(principal, id, body.positionMs(), body.paused());
    }

    @PostMapping("/{id}/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Stop playback: saves the final position (marks played at 90%) and frees server resources")
    void stop(Viewer principal, @PathVariable String id,
              @Valid @RequestBody StopRequest body) {
        playback.stop(principal, id, body.positionMs());
    }
}
