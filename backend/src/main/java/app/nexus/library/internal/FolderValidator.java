package app.nexus.library.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Component;

import app.nexus.common.config.NexusProperties;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;

/**
 * Validates media folders before they are added to a library (docs/05-security.md §3): must exist, be a directory,
 * must not be a system location or the Nexus data directory, and must not overlap another library folder.
 */
@Component
class FolderValidator {

    private final List<Path> forbidden;

    FolderValidator(NexusProperties properties) {
        List<Path> paths = new ArrayList<>();
        paths.add(properties.resolvedDataDir());
        addEnv(paths, "SystemRoot");
        addEnv(paths, "ProgramFiles");
        addEnv(paths, "ProgramFiles(x86)");
        addEnv(paths, "ProgramData");
        String home = System.getProperty("user.home");
        if (home != null) {
            paths.add(Path.of(home, "AppData"));
        }
        this.forbidden = paths.stream().map(FolderValidator::canonicalOrSelf).toList();
    }

    /** Returns the canonical path to store, or throws {@link ErrorCode#INVALID_LIBRARY_PATH}. */
    String validate(String rawPath, List<String> existingFolders) {
        Path path;
        try {
            path = Path.of(rawPath.strip());
        } catch (InvalidPathException e) {
            throw invalid("That is not a valid folder path.");
        }
        if (!path.isAbsolute()) {
            throw invalid("Use a full path, for example D:\\Movies.");
        }
        if (!Files.isDirectory(path)) {
            throw invalid("Folder not found or not accessible: " + path);
        }
        Path real = canonicalOrSelf(path);
        if (isSystemDriveRoot(real)) {
            throw invalid("The system drive root cannot be a media folder. Choose a folder on it instead.");
        }
        for (Path f : forbidden) {
            if (real.startsWith(f) || f.startsWith(real)) {
                throw invalid("System and application folders cannot be used as media folders.");
            }
        }
        for (String existing : existingFolders) {
            Path other = Path.of(existing);
            if (real.equals(other)) {
                throw new ApiException(ErrorCode.CONFLICT, "This folder is already part of a library.");
            }
            if (real.startsWith(other) || other.startsWith(real)) {
                throw invalid("This folder overlaps a folder that is already in a library: " + other);
            }
        }
        return real.toString();
    }

    private static boolean isSystemDriveRoot(Path real) {
        String systemDrive = System.getenv("SystemDrive");
        return systemDrive != null && real.getParent() == null
                && Objects.equals(real.getRoot(), Path.of(systemDrive + "\\").getRoot());
    }

    private static void addEnv(List<Path> paths, String name) {
        String value = System.getenv(name);
        if (value != null && !value.isBlank()) {
            paths.add(Path.of(value));
        }
    }

    private static Path canonicalOrSelf(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    private static ApiException invalid(String message) {
        return new ApiException(ErrorCode.INVALID_LIBRARY_PATH, message);
    }
}
