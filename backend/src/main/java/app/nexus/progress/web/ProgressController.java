package app.nexus.progress.web;

import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.identity.Viewer;
import app.nexus.progress.ProgressService;
import app.nexus.progress.ProgressService.HistoryEntry;

@RestController
@RequestMapping(path = "/api/v1/me", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Progress", description = "Watched state and history of the signed-in profile")
class ProgressController {

    private final ProgressService progress;

    ProgressController(ProgressService progress) {
        this.progress = progress;
    }

    @PostMapping("/played/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark a movie or episode watched (for a show or season: all its episodes)")
    void markPlayed(Viewer principal, @PathVariable long itemId) {
        progress.setPlayed(principal.userId(), itemId, true);
    }

    @DeleteMapping("/played/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mark unwatched (for a show or season: all its episodes)")
    void markUnplayed(Viewer principal, @PathVariable long itemId) {
        progress.setPlayed(principal.userId(), itemId, false);
    }

    @GetMapping("/history")
    @Operation(summary = "Watch history, newest first")
    List<HistoryEntry> history(Viewer principal,
                               @RequestParam(defaultValue = "50") int limit) {
        return progress.history(principal.userId(), Math.clamp(limit, 1, 500));
    }
}
