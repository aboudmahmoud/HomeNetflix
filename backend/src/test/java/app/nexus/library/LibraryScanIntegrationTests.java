package app.nexus.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import app.nexus.IntegrationTestSupport;

/**
 * End-to-end scan against the real fixture media from {@code shared/fixtures/generate-fixtures.ps1} (skipped if the
 * fixtures have not been generated). Each test works on its own copy under {@code build/test-media}, because the
 * system temp folder lives in AppData, which is (correctly) refused as a media folder.
 */
class LibraryScanIntegrationTests extends IntegrationTestSupport {

    private static final Path FIXTURES = Path.of("..", "shared", "fixtures", "media").toAbsolutePath().normalize();
    private static final Path WORK = Path.of("build", "test-media").toAbsolutePath();

    @BeforeAll
    static void requireFixtures() {
        assumeTrue(Files.isDirectory(FIXTURES.resolve("Movies")),
                "Fixture media missing; run shared/fixtures/generate-fixtures.ps1");
    }

    @Test
    void scanIdentifiesMoviesShowsAndAnimeWithTechnicalDetails() throws IOException {
        Path root = copyFixtures("full");
        long movies = createLibrary(unique("Movies"), "MOVIES", root.resolve("Movies"));
        long shows = createLibrary(unique("Shows"), "SHOWS", root.resolve("Shows"));
        long anime = createLibrary(unique("Anime"), "ANIME", root.resolve("Anime"));
        for (long id : List.of(movies, shows, anime)) {
            JsonNode job = awaitScan(id);
            assertThat(job.get("status").asString()).as(job.toString()).isEqualTo("COMPLETED");
            assertThat(job.get("errorCount").asInt()).isZero();
        }

        // Movies: 8 titles, the Sample folder is skipped.
        List<String> movieTitles = titles(movies, "MOVIE");
        assertThat(movieTitles).containsExactlyInAnyOrder("Fixture Classic", "Fixture Feature", "Fixture Home Video",
                "Fixture Nine", "Fixture Odyssey", "Fixture Surround", "Fixture UHD", "The Fixture Returns");

        JsonNode returns = detail(findId(movies, "MOVIE", "The Fixture Returns"));
        assertThat(returns.get("year").asInt()).isEqualTo(2021);
        JsonNode file = returns.get("files").get(0);
        assertThat(file.get("video").get("codec").asString()).isEqualTo("hevc");
        assertThat(file.get("video").get("width").asInt()).isEqualTo(1920);
        assertThat(file.get("video").get("bitDepth").asInt()).isEqualTo(10);
        assertThat(file.get("audio").valueStream().map(a -> a.get("codec").asString())).containsExactly("eac3", "aac");
        assertThat(file.get("subtitles").valueStream().map(s -> s.get("codec").asString())).containsExactly("subrip", "ass");
        assertThat(file.has("path")).as("no absolute paths in client responses").isFalse();

        JsonNode feature = detail(findId(movies, "MOVIE", "Fixture Feature"));
        var subs = feature.get("files").get(0).get("subtitles");
        assertThat(subs).hasSize(3); // embedded mov_text + Movie.en.srt + Movie.fr.forced.srt
        assertThat(subs.valueStream().filter(s -> s.get("external").asBoolean())
                .map(s -> s.get("language").asString() + (s.get("forced").asBoolean() ? "-forced" : "")))
                .containsExactlyInAnyOrder("eng", "fra-forced");

        // Shows: seasons and episodes, specials last, multi-episode file, date-based daily show.
        long showId = findId(shows, "SHOW", "Fixture Show");
        var seasons = http.get("/api/v1/items/" + showId + "/seasons").body();
        assertThat(seasons.valueStream().map(s -> s.get("title").asString())).containsExactly("Season 1", "Specials");
        var episodes = http.get("/api/v1/items/" + showId + "/episodes?season=1").body();
        assertThat(episodes.valueStream().map(e -> e.get("episodeNumber").asInt())).containsExactly(1, 2, 3);
        assertThat(episodes.get(2).get("episodeNumberEnd").asInt()).isEqualTo(4);
        assertThat(titles(shows, "SHOW")).containsExactlyInAnyOrder("Fixture Show", "Fixture Daily");

        // Anime: category ANIME, absolute numbering.
        long animeShow = findId(anime, "SHOW", "Fixture Anime");
        assertThat(detail(animeShow).get("category").asString()).isEqualTo("ANIME");
        assertThat(http.get("/api/v1/items/" + animeShow + "/episodes").body()).hasSize(2);


        // Folder view: folders and files as on disk, in file-manager order.
        var top = http.get("/api/v1/folders?kind=SHOWS").body();
        JsonNode showFolder = top.get("folders").valueStream()
                .filter(f -> f.get("name").asString().equals("Fixture Show")).findFirst().orElseThrow();
        assertThat(showFolder.get("fileCount").asInt()).isEqualTo(4);
        long rootId = showFolder.get("rootId").asLong();
        var show = http.get("/api/v1/folders?kind=SHOWS&root=" + rootId + "&path=Fixture%20Show").body();
        assertThat(show.get("folders").valueStream().map(f -> f.get("name").asString()))
                .containsExactly("Season 00", "Season 01");
        assertThat(show.get("breadcrumbs").valueStream().map(c -> c.get("name").asString())).containsExactly("Fixture Show");
        var season = http.get("/api/v1/folders?kind=SHOWS&root=" + rootId + "&path=Fixture%20Show/Season%2001").body();
        assertThat(season.get("folders")).isEmpty();
        assertThat(season.get("files").valueStream().map(f -> f.get("name").asString()))
                .containsExactly("Fixture.Show.S01E01", "Fixture.Show.S01E02", "Fixture.Show.S01E03-E04");
        assertThat(season.get("files").get(0).get("subtitle").asString()).startsWith("S1 E1");
        var fileThumb = http.request("GET", season.get("files").get(1).get("thumbnailUrl").asString() + "?w=320").send();
        assertThat(fileThumb.status()).isEqualTo(200);
        assertThat(fileThumb.header("Content-Type")).isEqualTo("image/jpeg");
        assertThat(http.get("/api/v1/folders?kind=ANIME").body().get("folders").valueStream()
                .map(f -> f.get("name").asString())).contains("Fixture Anime").doesNotContain("Fixture Show");
        var moviesTop = http.get("/api/v1/folders?kind=MOVIES").body();
        assertThat(moviesTop.get("folders").size() + moviesTop.get("files").size()).isPositive();
        assertThat(moviesTop.get("folders").valueStream().map(f -> f.get("name").asString()))
                .doesNotContain("Fixture Show", "Fixture Anime");

        // Search and home rows.
        var search = http.get("/api/v1/search?q=fixture%20ret").body();
        assertThat(search.valueStream().map(i -> i.get("title").asString())).contains("The Fixture Returns");
        var home = http.get("/api/v1/home").body();
        assertThat(home.valueStream().map(r -> r.get("id").asString())).contains("recently-added", "movies", "shows", "anime");

        // Thumbnail: a real JPEG frame.
        var thumb = http.request("GET", "/api/v1/items/" + showId + "/thumbnail?w=320").send();
        assertThat(thumb.status()).isEqualTo(200);
        assertThat(thumb.header("Content-Type")).isEqualTo("image/jpeg");
    }

    @Test
    void rescanIsIncrementalAndTracksRenamesAndDeletions() throws IOException {
        Path root = copyFixtures("changes");
        long library = createLibrary(unique("Changing"), "MOVIES", root.resolve("Movies"));
        awaitScan(library);
        long classicId = findId(library, "MOVIE", "Fixture Classic");

        JsonNode unchanged = scanAndWait(library);
        assertThat(unchanged.get("filesAdded").asInt()).isZero();
        assertThat(unchanged.get("filesUpdated").asInt()).isZero();

        // Rename: same content at a new path keeps the title (and later, its watch progress).
        Path movies = root.resolve("Movies");
        Files.createDirectories(movies.resolve("Classics"));
        Files.move(movies.resolve("Fixture Classic (1999).avi"), movies.resolve("Classics/Fixture Classic (1999).avi"));
        JsonNode renamed = scanAndWait(library);
        assertThat(renamed.get("filesAdded").asInt()).isZero();
        assertThat(findId(library, "MOVIE", "Fixture Classic")).isEqualTo(classicId);

        // Deletion: the title disappears from browsing (the file row is kept as MISSING for the grace period).
        Files.delete(movies.resolve("Fixture Nine (2017).webm"));
        JsonNode deleted = scanAndWait(library);
        assertThat(deleted.get("filesRemoved").asInt()).isEqualTo(1);
        assertThat(titles(library, "MOVIE")).doesNotContain("Fixture Nine");
    }

    @Test
    void unreachableFolderRemovesNothing() throws IOException {
        Path root = copyFixtures("offline");
        long library = createLibrary(unique("Offline"), "MOVIES", root.resolve("Movies"));
        awaitScan(library);
        int before = titles(library, "MOVIE").size();

        Files.move(root.resolve("Movies"), root.resolve("Movies-unplugged"));
        JsonNode scan = scanAndWait(library);
        assertThat(scan.get("filesRemoved").asInt()).isZero();
        assertThat(titles(library, "MOVIE")).hasSize(before);
        var folder = libraryJson(library).get("folders").get(0);
        assertThat(folder.get("available").asBoolean()).isFalse();
    }

    @Test
    void folderValidationRejectsSystemOverlappingAndMissingFolders() throws IOException {
        Path root = copyFixtures("validation");
        createLibrary(unique("Valid"), "MOVIES", root.resolve("Movies"));

        String windows = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        for (String bad : List.of(windows, root.resolve("Movies/Fixture UHD (2022)").toString(),
                root.resolve("does-not-exist").toString(), "relative\\path")) {
            var response = http.post("/api/v1/admin/libraries", Map.of("name", unique("Bad"), "contentType", "MOVIES",
                    "folders", List.of(bad), "scanNow", false));
            assertThat(response.status()).as(bad).isEqualTo(400);
            assertThat(response.code()).isEqualTo("INVALID_LIBRARY_PATH");
        }
    }

    @Test
    void everythingWorksWithoutSigningIn() {
        assertThat(http.get("/api/v1/home").status()).isEqualTo(200);
        assertThat(http.get("/api/v1/items?type=MOVIE").status()).isEqualTo(200);
        assertThat(http.get("/api/v1/admin/libraries").status()).isEqualTo(200);
        assertThat(http.post("/api/v1/auth/login", Map.of("username", "x", "password", "y")).status())
                .as("there is no sign-in endpoint").isEqualTo(404);
    }

    @Test
    void folderBrowserListsDirectoriesOnly() throws IOException {
        Path root = copyFixtures("browse");
        var listing = http.get("/api/v1/admin/filesystem/browse?path="
                + java.net.URLEncoder.encode(root.resolve("Movies").toString(), java.nio.charset.StandardCharsets.UTF_8)).body();
        assertThat(listing.get("directories").valueStream().map(d -> d.get("name").asString()))
                .contains("Fixture Feature (2020)", "Fixture UHD (2022)")
                .noneMatch(name -> name.endsWith(".avi"));
        assertThat(http.get("/api/v1/admin/filesystem/roots").body().size()).isPositive();
    }

    @Test
    void foldersAndFilesCanBeMovedToAnotherTabAndBack() throws IOException {
        Path root = copyFixtures("move");
        long shows = createLibrary(unique("Shows"), "SHOWS", root.resolve("Shows"));
        long movies = createLibrary(unique("Movies"), "MOVIES", root.resolve("Movies"));
        awaitScan(shows);
        awaitScan(movies);
        long showsRoot = libraryJson(shows).get("folders").get(0).get("id").asLong();
        long moviesRoot = libraryJson(movies).get("folders").get(0).get("id").asLong();
        long showId = findId(shows, "SHOW", "Fixture Show");

        // A whole show folder moves to Anime: it leaves TV Shows, its title becomes anime, with the same episodes.
        var moved = move(Map.of("root", showsRoot, "path", "Fixture Show", "kind", "ANIME"));
        assertThat(moved.status()).as(moved.toString()).isEqualTo(200);
        assertThat(moved.body().get("files").asInt()).isEqualTo(4);
        assertThat(folderNames("ANIME", showsRoot)).contains("Fixture Show");
        assertThat(folderNames("SHOWS", showsRoot)).doesNotContain("Fixture Show").contains("Fixture Daily");
        var animeTop = http.get("/api/v1/folders?kind=ANIME").body().get("folders").valueStream()
                .filter(f -> f.get("rootId").asLong() == showsRoot).findFirst().orElseThrow();
        assertThat(animeTop.get("moved").asBoolean()).isTrue();
        long animeShow = findId(shows, "SHOW", "Fixture Show");
        assertThat(detail(animeShow).get("category").asString()).isEqualTo("ANIME");
        assertThat(http.get("/api/v1/items/" + animeShow + "/episodes").body()).hasSize(4);

        // One file of a movie library moves to TV Shows on its own, and back to automatic.
        long fileId = http.get("/api/v1/folders?kind=MOVIES&root=" + moviesRoot).body().get("files").valueStream()
                .filter(f -> f.get("name").asString().startsWith("Fixture Classic")).findFirst().orElseThrow()
                .get("fileId").asLong();
        assertThat(move(Map.of("fileId", fileId, "kind", "SHOWS")).status()).isEqualTo(200);
        var showsFiles = http.get("/api/v1/folders?kind=SHOWS&root=" + moviesRoot).body().get("files");
        assertThat(showsFiles.valueStream().map(f -> f.get("fileId").asLong())).containsExactly(fileId);
        assertThat(showsFiles.get(0).get("moved").asBoolean()).isTrue();
        var reset = new java.util.HashMap<String, Object>();
        reset.put("fileId", fileId);
        reset.put("kind", null);
        assertThat(move(reset).status()).isEqualTo(200);
        assertThat(http.get("/api/v1/folders?kind=MOVIES&root=" + moviesRoot).body().get("files").valueStream()
                .map(f -> f.get("fileId").asLong())).contains(fileId);
        assertThat(titles(movies, "MOVIE")).contains("Fixture Classic");

        // Bad requests are refused without changing anything.
        assertThat(move(Map.of("root", showsRoot, "path", "No Such Folder", "kind", "ANIME")).status()).isEqualTo(404);
        assertThat(move(Map.of("root", showsRoot, "path", "Fixture Show", "kind", "CARTOONS")).status()).isEqualTo(400);
        assertThat(move(Map.of("kind", "ANIME")).status()).isEqualTo(400);
    }

    @Test
    void videosLyingDirectlyInALibraryFolderShowAsThatFoldersTile() throws IOException {
        Path root = copyFixtures("loose");
        long daily = createLibrary(unique("Daily"), "SHOWS", root.resolve("Shows").resolve("Fixture Daily"));
        awaitScan(daily);
        long rootId = libraryJson(daily).get("folders").get(0).get("id").asLong();

        var top = http.get("/api/v1/folders?kind=SHOWS").body();
        assertThat(top.get("files").valueStream().filter(f -> f.get("name").asString().startsWith("Fixture.Daily")))
                .as("no loose videos at the top level").isEmpty();
        var tile = top.get("folders").valueStream().filter(f -> f.get("rootId").asLong() == rootId).toList();
        assertThat(tile).hasSize(1);
        assertThat(tile.getFirst().get("name").asString()).isEqualTo("Fixture Daily");
        assertThat(tile.getFirst().get("path").asString()).isEmpty();

        var inside = http.get("/api/v1/folders?kind=SHOWS&root=" + rootId + "&path=").body();
        assertThat(inside.get("files")).hasSize(1);
        assertThat(inside.get("breadcrumbs").valueStream().map(c -> c.get("name").asString())).containsExactly("Fixture Daily");
    }

    private app.nexus.TestHttp.Response move(Map<String, ?> body) {
        return http.request("PUT", "/api/v1/folders/category").json(body).send();
    }

    private List<String> folderNames(String kind, long rootId) {
        return http.get("/api/v1/folders?kind=" + kind).body().get("folders").valueStream()
                .filter(f -> f.get("rootId").asLong() == rootId).map(f -> f.get("name").asString()).toList();
    }

    /** Each test copies ~70 MB of fixtures; remove the copies so repeated runs don't fill the disk. */
    @org.junit.jupiter.api.AfterAll
    static void deleteCopies() throws IOException {
        if (!Files.isDirectory(WORK)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(WORK)) {
            for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            // best effort: a file may still be open briefly on Windows; the next clean build removes it
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Path copyFixtures(String name) throws IOException {
        Path target = WORK.resolve(name + "-" + System.nanoTime());
        try (Stream<Path> paths = Files.walk(FIXTURES)) {
            for (Path source : paths.toList()) {
                Path rel = FIXTURES.relativize(source);
                if (rel.toString().startsWith(".work") || rel.toString().endsWith("expected.json")) {
                    continue;
                }
                Path dest = target.resolve(rel.toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(source, dest);
                }
            }
        }
        return target;
    }

    private long createLibrary(String name, String type, Path folder) {
        var response = http.post("/api/v1/admin/libraries",
                Map.of("name", name, "contentType", type, "folders", List.of(folder.toString())));
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
        return response.body().get("id").asLong();
    }

    private JsonNode libraryJson(long id) {
        return http.get("/api/v1/admin/libraries").body().valueStream()
                .filter(l -> l.get("id").asLong() == id).findFirst().orElseThrow();
    }

    private JsonNode scanAndWait(long libraryId) {
        var response = http.post("/api/v1/admin/libraries/" + libraryId + "/scan", null);
        assertThat(response.status()).isEqualTo(202);
        return awaitJob(response.body().get("id").asLong());
    }

    private JsonNode awaitScan(long libraryId) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        while (Instant.now().isBefore(deadline)) {
            var job = http.get("/api/v1/admin/scan-jobs?limit=50").body().valueStream()
                    .filter(j -> j.get("libraryId").asLong() == libraryId).findFirst();
            if (job.isPresent() && isFinished(job.get())) {
                return job.get();
            }
            sleep();
        }
        throw new AssertionError("Scan of library " + libraryId + " did not finish");
    }

    private JsonNode awaitJob(long jobId) {
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        while (Instant.now().isBefore(deadline)) {
            var job = http.get("/api/v1/admin/scan-jobs?limit=50").body().valueStream()
                    .filter(j -> j.get("id").asLong() == jobId).findFirst();
            if (job.isPresent() && isFinished(job.get())) {
                return job.get();
            }
            sleep();
        }
        throw new AssertionError("Scan job " + jobId + " did not finish");
    }

    private static boolean isFinished(JsonNode job) {
        return List.of("COMPLETED", "FAILED", "CANCELLED").contains(job.get("status").asString());
    }

    private List<String> titles(long libraryId, String type) {
        return items(type).stream().filter(i -> belongsTo(i, libraryId)).map(i -> i.get("title").asString()).toList();
    }

    private long findId(long libraryId, String type, String title) {
        return items(type).stream().filter(i -> belongsTo(i, libraryId) && i.get("title").asString().equals(title))
                .findFirst().orElseThrow(() -> new AssertionError(title + " not found")).get("id").asLong();
    }

    /** Items carry no library id, so tests match by the library's own titles via the detail-free id range. */
    private boolean belongsTo(JsonNode item, long libraryId) {
        Long owner = libraryOf.computeIfAbsent(item.get("id").asLong(), id -> jdbcLibraryOf(id));
        return owner != null && owner == libraryId;
    }

    private final Map<Long, Long> libraryOf = new java.util.concurrent.ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private Long jdbcLibraryOf(long itemId) {
        return jdbc.queryForObject("SELECT library_id FROM media_items WHERE id = ?", Long.class, itemId);
    }

    private List<JsonNode> items(String type) {
        return http.get("/api/v1/items?type=" + type + "&limit=200").body().get("items").valueStream().toList();
    }

    private JsonNode detail(long id) {
        return http.get("/api/v1/items/" + id).body();
    }

    private static void sleep() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
