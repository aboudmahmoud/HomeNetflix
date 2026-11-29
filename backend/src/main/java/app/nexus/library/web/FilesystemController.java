package app.nexus.library.web;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.DosFileAttributes;
import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;

/**
 * Folder picker for adding media folders. Admin-only (and localhost-only by default). Lists directories only,
 * never files or file contents.
 */
@RestController
@RequestMapping(path = "/api/v1/admin/filesystem", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Admin: libraries and scanning")
class FilesystemController {

    private static final int MAX_ENTRIES = 2000;

    record DriveResponse(String path, Long totalBytes, Long freeBytes) {
    }

    record DirectoryEntry(String name, String path) {
    }

    record BrowseResponse(String path, String parent, List<DirectoryEntry> directories, boolean truncated) {
    }

    @GetMapping("/roots")
    @Operation(summary = "Drives on the server PC with capacity and free space")
    List<DriveResponse> roots() {
        List<DriveResponse> drives = new ArrayList<>();
        for (File root : File.listRoots()) {
            Path path = root.toPath();
            Long total = null;
            Long free = null;
            try {
                FileStore store = Files.getFileStore(path);
                total = store.getTotalSpace();
                free = store.getUsableSpace();
            } catch (IOException e) {
                // e.g. empty card reader or disconnected network drive: still listed, without sizes
            }
            drives.add(new DriveResponse(path.toString(), total, free));
        }
        return drives;
    }

    @GetMapping("/browse")
    @Operation(summary = "Sub-folders of a folder on the server PC (hidden and system folders are omitted)")
    BrowseResponse browse(@RequestParam String path) {
        Path dir;
        try {
            dir = Path.of(path).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new ApiException(ErrorCode.INVALID_LIBRARY_PATH, "That is not a valid folder path.");
        }
        if (!Files.isDirectory(dir)) {
            throw new ApiException(ErrorCode.INVALID_LIBRARY_PATH, "Folder not found or not accessible.");
        }
        List<DirectoryEntry> entries = new ArrayList<>();
        boolean truncated = false;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, Files::isDirectory)) {
            for (Path child : stream) {
                if (isHidden(child)) {
                    continue;
                }
                if (entries.size() >= MAX_ENTRIES) {
                    truncated = true;
                    break;
                }
                entries.add(new DirectoryEntry(child.getFileName().toString(), child.toString()));
            }
        } catch (IOException e) {
            throw new ApiException(ErrorCode.INVALID_LIBRARY_PATH, "Folder cannot be read.");
        }
        entries.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
        Path parent = dir.getParent();
        return new BrowseResponse(dir.toString(), parent == null ? null : parent.toString(), entries, truncated);
    }

    private static boolean isHidden(Path dir) {
        String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
        if (name.startsWith(".") || name.startsWith("$")) {
            return true;
        }
        try {
            DosFileAttributes attrs = Files.readAttributes(dir, DosFileAttributes.class);
            return attrs.isHidden() || attrs.isSystem();
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }
}
