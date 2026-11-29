package app.nexus.library;

/**
 * Called by the scanner (on the scan thread) after files were discovered and probed, so the catalog can identify
 * unlinked files ({@link MediaFiles#unlinked}) and drop titles that no longer have any file.
 * Implemented by the catalog module; the library module never depends on the catalog.
 */
public interface LibraryScanHandler {

    void afterScan(long libraryId);
}
