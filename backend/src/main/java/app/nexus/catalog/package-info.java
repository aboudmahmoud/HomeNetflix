/**
 * Catalog module: titles (movies, shows, seasons, episodes) built from scanned files, plus the browse, detail,
 * home-row, search and thumbnail APIs. It identifies files through the library module's
 * {@link app.nexus.library.LibraryScanHandler} SPI and the metadata module's filename parser.
 *
 * <p>Read queries join {@code media_files} directly (SQL read model); writes to files only go through
 * {@link app.nexus.library.MediaFiles}.
 */
@ApplicationModule(displayName = "Catalog")
package app.nexus.catalog;

import org.springframework.modulith.ApplicationModule;
