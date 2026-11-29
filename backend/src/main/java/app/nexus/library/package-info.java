/**
 * Library module: libraries and their folders, the filesystem scanner, ffprobe analysis and the media-file inventory.
 * It is the only module that turns a file id into a filesystem path ({@link app.nexus.library.MediaPathResolver}).
 *
 * <p>Public API: {@link app.nexus.library.MediaFiles} (read/link files), {@link app.nexus.library.MediaPathResolver},
 * {@link app.nexus.library.LibraryScanHandler} (SPI the catalog implements to identify scanned files) and the
 * {@link app.nexus.library.ContentType} / {@link app.nexus.library.Category} enums.
 */
@ApplicationModule(displayName = "Library")
package app.nexus.library;

import org.springframework.modulith.ApplicationModule;
