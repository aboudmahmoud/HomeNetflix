package app.nexus.library.web;

import java.time.Instant;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.library.Category;
import app.nexus.library.ContentType;
import app.nexus.library.internal.Library;
import app.nexus.library.internal.LibraryFolder;
import app.nexus.library.internal.LibraryService;
import app.nexus.library.internal.ScanIssue;
import app.nexus.library.internal.ScanJob;
import app.nexus.library.internal.ScanService;

@RestController
@RequestMapping(path = "/api/v1/admin", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin: libraries and scanning")
class AdminLibraryController {

    private final LibraryService libraryService;
    private final ScanService scanService;

    AdminLibraryController(LibraryService libraryService, ScanService scanService) {
        this.libraryService = libraryService;
        this.scanService = scanService;
    }

    record CreateLibraryRequest(@NotBlank @Size(max = 64) String name, @NotNull ContentType contentType,
                                Category defaultCategory, @NotNull @Size(min = 1, max = 32) List<@NotBlank String> folders,
                                Boolean scanNow) {
    }

    record RenameLibraryRequest(@NotBlank @Size(max = 64) String name) {
    }

    record AddFolderRequest(@NotBlank @Size(max = 1024) String path) {
    }

    record FolderResponse(long id, String path, boolean available, Instant lastAvailableAt) {
        static FolderResponse of(LibraryFolder f) {
            return new FolderResponse(f.getId(), f.getPath(), f.isAvailable(), f.getLastAvailableAt());
        }
    }

    record LibraryResponse(long id, String name, ContentType contentType, Category defaultCategory,
                           List<FolderResponse> folders, Instant lastScanAt, Instant createdAt) {
        static LibraryResponse of(Library l) {
            return new LibraryResponse(l.getId(), l.getName(), l.getContentType(), l.getDefaultCategory(),
                    l.getFolders().stream().map(FolderResponse::of).toList(), l.getLastScanAt(), l.getCreatedAt());
        }
    }

    record ScanJobResponse(long id, Long libraryId, String trigger, String status, String phase, int filesTotal,
                           int filesDone, int filesAdded, int filesUpdated, int filesRemoved, int errorCount,
                           Instant startedAt, Instant finishedAt) {
        static ScanJobResponse of(ScanJob j) {
            return new ScanJobResponse(j.getId(), j.getLibraryId(), j.getTrigger().name(), j.getStatus().name(),
                    j.getPhase() == null ? null : j.getPhase().name(), j.getFilesTotal(), j.getFilesDone(),
                    j.getFilesAdded(), j.getFilesUpdated(), j.getFilesRemoved(), j.getErrorCount(),
                    j.getStartedAt(), j.getFinishedAt());
        }
    }

    record ScanIssueResponse(long id, String relativePath, String severity, String message) {
        static ScanIssueResponse of(ScanIssue i) {
            return new ScanIssueResponse(i.getId(), i.getRelativePath(), i.getSeverity().name(), i.getMessage());
        }
    }

    @GetMapping("/libraries")
    @Operation(summary = "List libraries with their folders")
    List<LibraryResponse> list() {
        return libraryService.list().stream().map(LibraryResponse::of).toList();
    }

    @PostMapping("/libraries")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a library; scans it immediately unless scanNow=false")
    LibraryResponse create(@Valid @RequestBody CreateLibraryRequest body) {
        Library library = libraryService.create(body.name(), body.contentType(), body.defaultCategory(), body.folders());
        if (!Boolean.FALSE.equals(body.scanNow())) {
            scanService.queue(library.getId(), ScanJob.Trigger.MANUAL);
        }
        return LibraryResponse.of(library);
    }

    @PatchMapping("/libraries/{id}")
    @Operation(summary = "Rename a library")
    LibraryResponse rename(@PathVariable long id, @Valid @RequestBody RenameLibraryRequest body) {
        return LibraryResponse.of(libraryService.rename(id, body.name()));
    }

    @DeleteMapping("/libraries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a library from Nexus (files on disk are never touched)")
    void delete(@PathVariable long id) {
        libraryService.delete(id);
    }

    @PostMapping("/libraries/{id}/folders")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Add a folder to a library")
    LibraryResponse addFolder(@PathVariable long id, @Valid @RequestBody AddFolderRequest body) {
        libraryService.addFolder(id, body.path());
        return LibraryResponse.of(libraryService.get(id));
    }

    @DeleteMapping("/libraries/{id}/folders/{folderId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a folder from a library (files on disk are never touched)")
    void removeFolder(@PathVariable long id, @PathVariable long folderId) {
        libraryService.removeFolder(id, folderId);
    }

    @PostMapping("/libraries/{id}/scan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Queue a scan (returns the already queued/running job if there is one)")
    ScanJobResponse scan(@PathVariable long id) {
        return ScanJobResponse.of(scanService.queue(id, ScanJob.Trigger.MANUAL));
    }

    @PostMapping("/libraries/scan")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Queue a scan of every library")
    List<ScanJobResponse> scanAll() {
        return libraryService.list().stream()
                .map(l -> ScanJobResponse.of(scanService.queue(l.getId(), ScanJob.Trigger.MANUAL))).toList();
    }

    @GetMapping("/scan-jobs")
    @Operation(summary = "Recent scan jobs, newest first, with live progress")
    List<ScanJobResponse> scanJobs(@RequestParam(defaultValue = "20") int limit) {
        return scanService.recent(Math.clamp(limit, 1, 200)).stream().map(ScanJobResponse::of).toList();
    }

    @DeleteMapping("/scan-jobs/{id}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Cancel a queued or running scan")
    void cancel(@PathVariable long id) {
        scanService.cancel(id);
    }

    @GetMapping("/scan-jobs/{id}/issues")
    @Operation(summary = "Files that could not be read or analysed during a scan")
    List<ScanIssueResponse> issues(@PathVariable long id, @RequestParam(defaultValue = "200") int limit) {
        return scanService.issues(id, Math.clamp(limit, 1, 1000)).stream().map(ScanIssueResponse::of).toList();
    }
}
