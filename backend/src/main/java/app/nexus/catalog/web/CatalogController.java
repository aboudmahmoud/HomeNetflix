package app.nexus.catalog.web;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import app.nexus.catalog.internal.CatalogQueries;
import app.nexus.catalog.internal.CatalogQueries.EpisodeRef;
import app.nexus.catalog.internal.CatalogQueries.EpisodeSummary;
import app.nexus.catalog.internal.CatalogQueries.HomeRow;
import app.nexus.catalog.internal.CatalogQueries.ItemCard;
import app.nexus.catalog.internal.CatalogQueries.ItemDetail;
import app.nexus.catalog.internal.CatalogQueries.Page;
import app.nexus.catalog.internal.CatalogQueries.SeasonSummary;
import app.nexus.catalog.internal.FolderQueries;
import app.nexus.catalog.internal.FolderQueries.FolderListing;
import app.nexus.catalog.internal.ThumbnailService;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.identity.Viewer;

@RestController
@RequestMapping(path = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Catalog", description = "Browse, details, home rows, search and thumbnails")
class CatalogController {

    private static final int MAX_LIMIT = 200;

    private final CatalogQueries queries;
    private final ThumbnailService thumbnails;
    private final FolderQueries folders;

    CatalogController(CatalogQueries queries, ThumbnailService thumbnails, FolderQueries folders) {
        this.folders = folders;
        this.queries = queries;
        this.thumbnails = thumbnails;
    }

    @GetMapping("/home")
    @Operation(summary = "Home screen rows for the signed-in profile (only non-empty rows are returned)")
    List<HomeRow> home(Viewer principal) {
        return queries.home(principal.userId());
    }

    @GetMapping("/me/continue-watching")
    @Operation(summary = "Partially watched movies and the next episode of shows in progress")
    List<ItemCard> continueWatching(Viewer principal) {
        return queries.continueWatching(principal.userId(), 40);
    }

    @GetMapping("/items")
    @Operation(summary = "Browse movies and shows with filters, sorting and cursor pagination")
    Page items(@RequestParam(required = false) String type,
               @RequestParam(required = false) String category,
               @RequestParam(defaultValue = "title") String sort,
               @RequestParam(required = false) String cursor,
               @RequestParam(defaultValue = "50") int limit) {
        if (type != null && !type.equals("MOVIE") && !type.equals("SHOW")) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "type must be MOVIE or SHOW.");
        }
        CatalogQueries.Sort order = switch (sort) {
            case "title" -> CatalogQueries.Sort.TITLE;
            case "-addedAt" -> CatalogQueries.Sort.RECENT;
            case "-year" -> CatalogQueries.Sort.YEAR;
            default -> throw new ApiException(ErrorCode.BAD_REQUEST, "sort must be title, -addedAt or -year.");
        };
        return queries.browse(type, category, order, cursor, Math.clamp(limit, 1, MAX_LIMIT));
    }

    @GetMapping("/items/{id}")
    @Operation(summary = "Title details with the profile's progress; files and tracks for movies/episodes, seasons and next-up for shows")
    ItemDetail item(Viewer principal, @PathVariable long id) {
        return queries.detail(id, principal.userId());
    }

    @GetMapping("/items/{id}/seasons")
    @Operation(summary = "Seasons of a show")
    List<SeasonSummary> seasons(@PathVariable long id) {
        return queries.seasons(id);
    }

    @GetMapping("/items/{id}/episodes")
    @Operation(summary = "Episodes of a show with the profile's progress, optionally for one season")
    List<EpisodeSummary> episodes(Viewer principal, @PathVariable long id,
                                  @RequestParam(required = false) Integer season) {
        return queries.episodes(id, season, principal.userId());
    }

    @GetMapping("/items/{id}/next-up")
    @Operation(summary = "The episode \"Play\" should start for a show (in progress, next unwatched, or the first)")
    ResponseEntity<EpisodeRef> nextUp(Viewer principal, @PathVariable long id) {
        return queries.nextUp(principal.userId(), id, true).map(ResponseEntity::ok)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "No episodes to play."));
    }


    @GetMapping("/folders")
    @Operation(summary = "Movies, shows or anime as they are laid out on disk: the folders and files inside one folder, "
            + "in file-manager order. Without root/path, the top level of every matching library.")
    FolderListing folders(Viewer principal, @RequestParam String kind,
                          @RequestParam(required = false) Long root,
                          @RequestParam(required = false) String path) {
        FolderQueries.Kind k = switch (kind) {
            case "MOVIES" -> FolderQueries.Kind.MOVIES;
            case "ANIME" -> FolderQueries.Kind.ANIME;
            case "SHOWS" -> FolderQueries.Kind.SHOWS;
            default -> throw new ApiException(ErrorCode.BAD_REQUEST, "kind must be MOVIES, SHOWS or ANIME.");
        };
        return folders.list(k, root, path, principal.userId());
    }

    @GetMapping("/search")
    @Operation(summary = "Instant search across movie and show titles")
    List<ItemCard> search(@RequestParam("q") String query, @RequestParam(defaultValue = "20") int limit) {
        return queries.search(query, Math.clamp(limit, 1, 50));
    }

    @GetMapping(path = "/items/{id}/thumbnail", produces = MediaType.IMAGE_JPEG_VALUE)
    @Operation(summary = "Frame-grab thumbnail (JPEG) for a title; w = 320, 640 or 1280")
    ResponseEntity<Resource> thumbnail(@PathVariable long id, @RequestParam(defaultValue = "640") int w) {
        Path file = thumbnails.thumbnail(id, w);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .contentType(MediaType.IMAGE_JPEG)
                .body(new FileSystemResource(file));
    }

    @GetMapping(path = "/files/{fileId}/thumbnail", produces = MediaType.IMAGE_JPEG_VALUE)
    @Operation(summary = "Frame-grab thumbnail (JPEG) of one file, used by the folder view; w = 320, 640 or 1280")
    ResponseEntity<Resource> fileThumbnail(@PathVariable long fileId, @RequestParam(defaultValue = "640") int w) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .contentType(MediaType.IMAGE_JPEG)
                .body(new FileSystemResource(thumbnails.fileThumbnail(fileId, w)));
    }
}
