package app.nexus.library.internal;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.library.Category;
import app.nexus.library.ContentType;
import app.nexus.library.LibraryScanHandler;

/** Administration of libraries and their folders. Removing a library or folder never touches files on disk. */
@Service
public class LibraryService {

    private final LibraryRepository libraries;
    private final LibraryFolderRepository folders;
    private final FolderValidator validator;
    private final ObjectProvider<LibraryScanHandler> handlers;
    private final Clock clock;

    LibraryService(LibraryRepository libraries, LibraryFolderRepository folders, FolderValidator validator,
                   ObjectProvider<LibraryScanHandler> handlers, Clock clock) {
        this.libraries = libraries;
        this.folders = folders;
        this.validator = validator;
        this.handlers = handlers;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<Library> list() {
        List<Library> all = libraries.findAllByOrderByNameAsc();
        all.forEach(l -> l.getFolders().size()); // initialise folders inside the transaction
        return all;
    }

    @Transactional(readOnly = true)
    public Library get(long id) {
        Library library = find(id);
        library.getFolders().size();
        return library;
    }

    @Transactional
    public Library create(String name, ContentType contentType, Category defaultCategory, List<String> folderPaths) {
        if (libraries.existsByName(name.strip())) {
            throw new ApiException(ErrorCode.LIBRARY_NAME_TAKEN, "A library with that name already exists.");
        }
        Library library = new Library(name.strip(), contentType, clock.instant());
        library.setDefaultCategory(defaultCategory);
        List<String> known = existingPaths();
        for (String raw : folderPaths) {
            String canonical = validator.validate(raw, known);
            library.addFolder(canonical);
            known.add(canonical);
        }
        return libraries.save(library);
    }

    @Transactional
    public Library rename(long id, String name) {
        Library library = find(id);
        if (!library.getName().equals(name.strip()) && libraries.existsByName(name.strip())) {
            throw new ApiException(ErrorCode.LIBRARY_NAME_TAKEN, "A library with that name already exists.");
        }
        library.setName(name.strip());
        library.getFolders().size();
        return library;
    }

    @Transactional
    public void delete(long id) {
        libraries.delete(find(id)); // folders, files, streams and titles cascade in the database
    }

    @Transactional
    public Library addFolder(long libraryId, String rawPath) {
        Library library = find(libraryId);
        library.addFolder(validator.validate(rawPath, existingPaths()));
        return library;
    }

    /** Not transactional itself: the folder delete commits first, then the catalog prunes titles in its own work. */
    public void removeFolder(long libraryId, long folderId) {
        LibraryFolder folder = folders.findById(folderId)
                .filter(f -> f.getLibrary().getId() == libraryId) // proxy id access, no lazy load
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Folder not found in this library."));
        folders.delete(folder); // its files and streams cascade in the database
        for (LibraryScanHandler handler : handlers) {
            handler.afterScan(libraryId); // drop titles whose only files were in that folder
        }
    }

    private List<String> existingPaths() {
        return new ArrayList<>(folders.findAllByOrderByPathAsc().stream().map(LibraryFolder::getPath).toList());
    }

    private Library find(long id) {
        return libraries.findById(id).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Library not found."));
    }
}
