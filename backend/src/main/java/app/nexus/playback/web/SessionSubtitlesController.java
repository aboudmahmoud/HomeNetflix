package app.nexus.playback.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.identity.Viewer;
import app.nexus.library.Subtitles;
import app.nexus.library.Subtitles.Candidate;
import app.nexus.playback.internal.PlaybackService;
import app.nexus.playback.internal.PlaybackService.SubtitleOption;

/**
 * Adding subtitles from the player, on any device: find subtitle files in the library folders, attach one, upload
 * one from the device, or remove one that was added. Every change answers with the session's new subtitle list.
 */
@RestController
@RequestMapping(path = "/api/v1/playback/sessions/{id}/subtitles", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Playback")
class SessionSubtitlesController {

    record AttachRequest(@NotBlank String path, String language) {
    }

    private final PlaybackService playback;
    private final Subtitles subtitles;

    SessionSubtitlesController(PlaybackService playback, Subtitles subtitles) {
        this.playback = playback;
        this.subtitles = subtitles;
    }

    @GetMapping
    @Operation(summary = "The session's subtitle list (after subtitles were added on another device)")
    List<SubtitleOption> list(Viewer principal, @PathVariable String id) {
        return playback.refreshSubtitles(principal, id);
    }

    @GetMapping("/candidates")
    @Operation(summary = "Subtitle files in the video's library folder that are not attached yet: near the video, "
            + "or the whole library folder when q is given (every word must appear in the path)")
    List<Candidate> candidates(Viewer principal, @PathVariable String id, @RequestParam(required = false) String q) {
        return subtitles.candidates(playback.fileOf(principal, id), q);
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Add a subtitle file found in the library (path from candidates); language is optional")
    List<SubtitleOption> attach(Viewer principal, @PathVariable String id, @Valid @RequestBody AttachRequest body) {
        subtitles.attach(playback.fileOf(principal, id), body.path(), body.language());
        return playback.refreshSubtitles(principal, id);
    }

    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a subtitle file (.srt, .ass, .ssa or .vtt, up to 5 MB) from this device; "
            + "it is kept on the server, never written next to the video")
    List<SubtitleOption> upload(Viewer principal, @PathVariable String id, @RequestPart("file") MultipartFile file,
                                @RequestParam(required = false) String language) throws IOException {
        if (file.isEmpty()) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Choose a subtitle file.");
        }
        try (InputStream in = file.getInputStream()) {
            subtitles.upload(playback.fileOf(principal, id), file.getOriginalFilename(), file.getSize(), in, language);
        }
        return playback.refreshSubtitles(principal, id);
    }

    @DeleteMapping("/{streamId}")
    @Operation(summary = "Remove subtitles that were added from a player (negative stream id)")
    List<SubtitleOption> remove(Viewer principal, @PathVariable String id, @PathVariable long streamId) {
        subtitles.remove(playback.fileOf(principal, id), streamId);
        return playback.refreshSubtitles(principal, id);
    }
}
