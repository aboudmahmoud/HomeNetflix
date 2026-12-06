package app.nexus.playback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

import app.nexus.IntegrationTestSupport;
import app.nexus.progress.ProgressService;
import app.nexus.system.SettingsService;

/** Real playback against the FFmpeg-generated fixtures: Range requests, HLS remux/transcode, subtitles, progress. */
class PlaybackIntegrationTests extends IntegrationTestSupport {

    private static final Path FIXTURES = Path.of("..", "shared", "fixtures", "media").toAbsolutePath().normalize();
    private static final Path WORK = Path.of("build", "test-media-playback").toAbsolutePath();
    private static final Map<String, Long> LIBRARIES = new HashMap<>();

    /** A Chrome-like browser: no HEVC, no AC3/E-AC3, no MKV. */
    private static final Map<String, Object> CHROME = Map.of(
            "containers", List.of("mp4", "webm", "mov"),
            "videoCodecs", List.of("h264", "vp9", "av1"),
            "audioCodecs", List.of("aac", "mp3", "opus"),
            "protocols", List.of("http", "hls"));
    private static final Map<String, Object> HEVC_BROWSER = Map.of(
            "containers", List.of("mp4", "webm", "mov"),
            "videoCodecs", List.of("h264", "hevc", "vp9", "av1"),
            "audioCodecs", List.of("aac", "mp3", "opus"),
            "protocols", List.of("http", "hls"));

    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ProgressService progress;
    @Autowired
    SettingsService settings;

    @BeforeAll
    static void requireFixtures() {
        assumeTrue(Files.isDirectory(FIXTURES.resolve("Movies")), "Fixture media missing; run shared/fixtures/generate-fixtures.ps1");
    }

    @BeforeEach
    synchronized void libraries() throws IOException {
        if (!LIBRARIES.isEmpty()) {
            return;
        }
        Path root = WORK.resolve("lib-" + System.nanoTime());
        copy(FIXTURES, root);
        LIBRARIES.put("movies", createAndScan(unique("PlayMovies"), "MOVIES", root.resolve("Movies")));
        LIBRARIES.put("shows", createAndScan(unique("PlayShows"), "SHOWS", root.resolve("Shows")));
    }

    @AfterAll
    static void cleanup() {
        if (Files.isDirectory(WORK)) {
            try (Stream<Path> paths = Files.walk(WORK)) {
                paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // best effort
            }
        }
    }

    @Test
    void directPlayServesTheOriginalFileWithRangeRequestsAndSignedUrls() {
        JsonNode session = start(movie("Fixture Feature"), CHROME);
        assertThat(session.get("method").asString()).isEqualTo("DIRECT_PLAY");
        assertThat(session.get("protocol").asString()).isEqualTo("HTTP");
        String url = session.get("streamUrl").asString();

        var range = http.request("GET", url).header("Range", "bytes=0-99").send(); // no Authorization header
        assertThat(range.status()).isEqualTo(206);
        assertThat(range.header("Content-Range")).startsWith("bytes 0-99/");
        assertThat(range.header("Content-Type")).isEqualTo("video/mp4");
        assertThat(range.header("Content-Length")).isEqualTo("100");

        String tampered = url.replaceFirst("/([0-9]+)\\.([A-Za-z0-9_-]+)/file$", "/$1.AAAA$2/file");
        assertThat(http.request("GET", tampered).send().status()).isEqualTo(403);
        stop(session, 0);
    }

    @Test
    void dashboardListsActiveStreamsWithTheirDevice() {
        JsonNode session = start(movie("Fixture Feature"), CHROME);
        JsonNode dashboard = http.get("/api/v1/admin/dashboard").body();

        JsonNode stream = null;
        for (JsonNode s : dashboard.get("streams")) {
            if (s.get("sessionId").asString().equals(id(session))) {
                stream = s;
            }
        }
        assertThat(stream).as(dashboard.toString()).isNotNull();
        assertThat(stream.get("title").asString()).isEqualTo("Fixture Feature");
        assertThat(stream.get("method").asString()).isEqualTo("DIRECT_PLAY");
        assertThat(stream.get("transcoding").asBoolean()).isFalse();
        assertThat(stream.get("client").asString()).endsWith("· this PC");
        assertThat(dashboard.get("server").get("port").asInt()).isPositive();
        assertThat(dashboard.get("disks").size()).isPositive();

        stop(session, 0);
        assertThat(http.get("/api/v1/admin/dashboard").body().get("streams").toString()).doesNotContain(id(session));
    }

    @Test
    void mkvWithUnsupportedAudioIsRemuxedToHls() {
        JsonNode session = start(movie("The Fixture Returns"), HEVC_BROWSER);
        assertThat(session.get("method").asString()).isEqualTo("DIRECT_STREAM");
        assertThat(session.get("protocol").asString()).isEqualTo("HLS");
        assertThat(session.get("video").get("transcoded").asBoolean()).isFalse();
        assertThat(session.get("audioTracks")).hasSize(2);

        String playlist = awaitText(session.get("streamUrl").asString());
        assertThat(playlist).startsWith("#EXTM3U").contains("init.mp4").contains("seg00000.m4s");
        String base = session.get("streamUrl").asString().replace("index.m3u8", "");
        assertThat(http.request("GET", base + "init.mp4").send().status()).isEqualTo(200);
        var segment = http.request("GET", base + "seg00000.m4s").send();
        assertThat(segment.status()).isEqualTo(200);
        assertThat(segment.header("Content-Type")).isEqualTo("video/iso.segment");
        stop(session, 0);
    }

    @Test
    void unsupportedVideoIsTranscodedAndSeekingStartsANewGeneration() {
        JsonNode session = start(movie("Fixture Classic"), CHROME);
        assertThat(session.get("method").asString()).isEqualTo("TRANSCODE");
        assertThat(session.get("reasons").valueStream().map(JsonNode::asString)).contains("VIDEO_CODEC_NOT_SUPPORTED:mpeg4");
        assertThat(awaitText(session.get("streamUrl").asString())).contains("#EXTM3U");

        var seek = http.patch("/api/v1/playback/sessions/" + id(session), Map.of("positionMs", 12_000));
        assertThat(seek.status()).as(seek.toString()).isEqualTo(200);
        assertThat(seek.body().get("streamOffsetMs").asLong()).isEqualTo(12_000);
        assertThat(seek.body().get("streamUrl").asString()).contains("/g2/");
        assertThat(awaitText(seek.body().get("streamUrl").asString())).contains("#EXTM3U");
        assertThat(http.request("GET", session.get("streamUrl").asString()).send().status())
                .as("the previous generation is gone").isEqualTo(404);
        stop(seek.body(), 12_000);
    }

    @Test
    void copiedVideoStartsOnTheKeyframeAndReportsItsRealOffset() {
        long showId = Long.parseLong(id(items("SHOW").stream()
                .filter(i -> i.get("title").asString().equals("Fixture Show")).findFirst().orElseThrow()));
        long e1 = http.get("/api/v1/items/" + showId + "/episodes?season=1").body().get(0).get("id").asLong();
        var response = http.post("/api/v1/playback/sessions",
                Map.of("mediaItemId", e1, "startPositionMs", 24_000, "deviceProfile", CHROME));
        JsonNode session = response.body();
        assertThat(session.get("method").asString()).isEqualTo("DIRECT_STREAM");
        // The fixture has a keyframe roughly every 10.4 s (x264 default GOP of 250 frames at 24 fps), so a copy
        // can't start at 24 s; the server must report the earlier keyframe it really starts on.
        long offset = session.get("streamOffsetMs").asLong();
        assertThat(offset).isLessThan(24_000).isGreaterThan(10_000);
        assertThat(awaitText(session.get("streamUrl").asString())).contains("#EXTM3U");
        stop(session, offset);
    }

    @Test
    void subtitlesAreServedAsWebVtt() {
        JsonNode session = start(movie("Fixture Feature"), CHROME);
        var subs = session.get("subtitles");
        assertThat(subs).hasSize(3);
        JsonNode sidecar = subs.valueStream().filter(s -> s.get("external").asBoolean() && "eng".equals(s.get("language").asString()))
                .findFirst().orElseThrow();
        var vtt = http.request("GET", sidecar.get("url").asString()).send();
        assertThat(vtt.status()).isEqualTo(200);
        assertThat(vtt.header("Content-Type")).startsWith("text/vtt");
        assertThat(vtt.text()).startsWith("WEBVTT").contains("English line 1");

        JsonNode embedded = subs.valueStream().filter(s -> !s.get("external").asBoolean()).findFirst().orElseThrow();
        assertThat(http.request("GET", embedded.get("url").asString()).send().text()).startsWith("WEBVTT");
        stop(session, 0);
    }

    @Test
    void subtitlesCanBeFoundInTheLibraryUploadedAndRemovedFromThePlayer() {
        JsonNode session = start(movie("Fixture Odyssey"), CHROME);
        String base = "/api/v1/playback/sessions/" + id(session) + "/subtitles";
        assertThat(session.get("subtitles")).isEmpty();

        // Nearby: the other movie's subtitle files in the neighbouring folder.
        var nearby = http.get(base + "/candidates").body();
        assertThat(nearby.valueStream().map(c -> c.get("name").asString()))
                .contains("Fixture Feature (2020).en.srt", "Fixture Feature (2020).fr.forced.srt");
        // Search: every word must appear in the path.
        var found = http.get(base + "/candidates?q=fr%20forced").body();
        assertThat(found.valueStream().map(c -> c.get("name").asString())).containsExactly("Fixture Feature (2020).fr.forced.srt");
        JsonNode english = nearby.valueStream().filter(c -> c.get("name").asString().endsWith(".en.srt")).findFirst().orElseThrow();
        assertThat(english.get("language").asString()).isEqualTo("eng");

        // Attach from the library.
        var attached = http.post(base, Map.of("path", english.get("path").asString())).body();
        assertThat(attached).hasSize(1);
        assertThat(attached.get(0).get("added").asBoolean()).isTrue();
        assertThat(attached.get(0).get("id").asLong()).isNegative();
        assertThat(awaitText(attached.get(0).get("url").asString())).startsWith("WEBVTT").contains("English line 1");
        assertThat(http.post(base, Map.of("path", english.get("path").asString())).status()).isEqualTo(409);
        assertThat(http.post(base, Map.of("path", "../../../Windows/win.ini")).status()).isEqualTo(404);

        // Upload an Arabic subtitle saved in the Windows-1256 code page: shown as proper Arabic.
        byte[] arabic = "1\r\n00:00:01,000 --> 00:00:02,000\r\nمرحبا بكم في البيت\r\n"
                .getBytes(java.nio.charset.Charset.forName("windows-1256"));
        var uploaded = http.request("POST", base + "/upload").file("file", "My subtitles.ar.srt", arabic).send();
        assertThat(uploaded.status()).as(uploaded.toString()).isEqualTo(200);
        JsonNode upload = uploaded.body().valueStream().filter(s -> "ara".equals(s.get("language").asString())).findFirst().orElseThrow();
        assertThat(upload.get("title").asString()).isEqualTo("My subtitles.ar.srt");
        assertThat(awaitText(upload.get("url").asString())).contains("مرحبا بكم في البيت");
        assertThat(http.request("POST", base + "/upload").file("file", "virus.exe", new byte[] {1, 2}).send().status()).isEqualTo(400);

        // Remove both; a subtitle that came with the video cannot be removed.
        assertThat(http.delete(base + "/" + upload.get("id").asLong()).body()).hasSize(1);
        assertThat(http.delete(base + "/" + attached.get(0).get("id").asLong()).body()).isEmpty();
        assertThat(http.delete(base + "/5").status()).isEqualTo(400);
        stop(session, 0);
    }

    @Test
    void stoppingNearTheEndMarksPlayedAndRecordsHistory() {
        long featureId = movie("Fixture Feature");
        JsonNode session = start(featureId, CHROME);
        assertThat(http.post("/api/v1/playback/sessions/" + id(session) + "/heartbeat",
                Map.of("positionMs", 20_000, "paused", false)).status()).isEqualTo(204);
        stop(session, 57_000); // 95 % of 60 s

        JsonNode detail = http.get("/api/v1/items/" + featureId).body();
        assertThat(detail.get("progress").get("played").asBoolean()).isTrue();
        var history = http.get("/api/v1/me/history").body();
        assertThat(history.valueStream().filter(h -> h.get("itemId").asLong() == featureId).findFirst().orElseThrow()
                .get("completed").asBoolean()).isTrue();

        assertThat(http.delete("/api/v1/me/played/" + featureId).status()).isEqualTo(204);
        assertThat(http.get("/api/v1/items/" + featureId).body().get("progress").get("played").asBoolean()).isFalse();
    }

    @Test
    void resumePositionIsUsedWhenNoStartIsGiven() {
        long userId = app.nexus.identity.Viewer.HOUSEHOLD.userId();
        long returnsId = movie("The Fixture Returns");
        progress.recordPosition(userId, returnsId, 30_000, 3_600_000L); // pretend a 1-hour film, stopped at 30 min... of a 60 s file
        progress.recordPosition(userId, returnsId, 90_000, 3_600_000L);

        JsonNode session = start(returnsId, HEVC_BROWSER);
        assertThat(session.get("startPositionMs").asLong()).isZero()
                .as("a resume point past the real end of the file restarts from the beginning");
        stop(session, 0);
        assertThat(progress.resumePosition(userId, returnsId)).isEqualTo(90_000);
    }

    @Test
    void nextUpAndContinueWatchingFollowEpisodeOrder() {
        long showId = Long.parseLong(id(items("SHOW").stream().filter(i -> i.get("title").asString().equals("Fixture Show")).findFirst().orElseThrow()));
        var episodes = http.get("/api/v1/items/" + showId + "/episodes?season=1").body();
        long e1 = episodes.get(0).get("id").asLong();
        long e2 = episodes.get(1).get("id").asLong();

        assertThat(http.get("/api/v1/items/" + showId + "/next-up").body().get("id").asLong()).isEqualTo(e1);
        JsonNode session = start(showId, CHROME); // playing a show starts its next-up episode
        assertThat(session.get("itemId").asLong()).isEqualTo(e1);
        assertThat(session.get("nextEpisode").get("id").asLong()).isEqualTo(e2);
        stop(session, 29_000); // finished E1

        assertThat(http.get("/api/v1/items/" + showId + "/next-up").body().get("id").asLong()).isEqualTo(e2);
        var home = http.get("/api/v1/home").body();
        JsonNode cw = home.valueStream().filter(r -> r.get("id").asString().equals("continue-watching")).findFirst().orElseThrow();
        assertThat(cw.get("items").valueStream().map(c -> c.get("id").asLong())).contains(e2);
        assertThat(http.get("/api/v1/items/" + showId + "/episodes?season=1").body().get(0).get("played").asBoolean()).isTrue();
    }

    @Test
    void transcodeLimitIsEnforced() {
        settings.put("transcoding.maxConcurrent", 1);
        try {
            JsonNode first = start(movie("Fixture Classic"), CHROME);
            var second = http.post("/api/v1/playback/sessions", Map.of("mediaItemId", movie("Fixture Classic"),
                    "startPositionMs", 0, "deviceProfile", CHROME));
            assertThat(second.status()).isEqualTo(409);
            assertThat(second.code()).isEqualTo("PLAYBACK_TRANSCODE_LIMIT");
            stop(first, 0);
        } finally {
            settings.put("transcoding.maxConcurrent", 2);
        }
    }

    @Test
    void unknownSessionIsNotFound() {
        assertThat(http.post("/api/v1/playback/sessions/" + java.util.UUID.randomUUID() + "/heartbeat",
                Map.of("positionMs", 1000, "paused", false)).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode start(long itemId, Map<String, Object> profile) {
        var response = http.post("/api/v1/playback/sessions",
                Map.of("mediaItemId", itemId, "startPositionMs", 0, "deviceProfile", profile));
        assertThat(response.status()).as(response.toString()).isEqualTo(201);
        return response.body();
    }

    private void stop(JsonNode session, long positionMs) {
        assertThat(http.post("/api/v1/playback/sessions/" + id(session) + "/stop", Map.of("positionMs", positionMs)).status()).isEqualTo(204);
    }

    private static String id(JsonNode node) {
        return node.has("sessionId") ? node.get("sessionId").asString() : node.get("id").asString();
    }

    private String awaitText(String url) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(60));
        while (Instant.now().isBefore(deadline)) {
            var response = http.request("GET", url).send();
            if (response.status() == 200) {
                return response.text();
            }
            assertThat(response.status()).as(response.toString()).isIn(200, 503);
        }
        throw new AssertionError("Stream not ready: " + url);
    }

    private long movie(String title) {
        return Long.parseLong(id(items("MOVIE").stream()
                .filter(i -> i.get("title").asString().equals(title)
                        && LIBRARIES.get("movies").equals(jdbc.queryForObject("SELECT library_id FROM media_items WHERE id = ?",
                        Long.class, i.get("id").asLong())))
                .findFirst().orElseThrow(() -> new AssertionError(title))));
    }

    private List<JsonNode> items(String type) {
        return http.get("/api/v1/items?type=" + type + "&limit=200").body().get("items").valueStream()
                .filter(i -> {
                    Long lib = jdbc.queryForObject("SELECT library_id FROM media_items WHERE id = ?", Long.class, i.get("id").asLong());
                    return LIBRARIES.containsValue(lib);
                }).toList();
    }

    private long createAndScan(String name, String type, Path folder) {
        var created = http.post("/api/v1/admin/libraries",
                Map.of("name", name, "contentType", type, "folders", List.of(folder.toString())));
        assertThat(created.status()).as(created.toString()).isEqualTo(201);
        long libraryId = created.body().get("id").asLong();
        Instant deadline = Instant.now().plus(Duration.ofMinutes(2));
        while (Instant.now().isBefore(deadline)) {
            var job = http.get("/api/v1/admin/scan-jobs?limit=50").body().valueStream()
                    .filter(j -> j.get("libraryId").asLong() == libraryId).findFirst();
            if (job.isPresent() && job.get().get("status").asString().equals("COMPLETED")) {
                return libraryId;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        throw new AssertionError("Scan did not finish");
    }

    private static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path source : paths.toList()) {
                Path rel = from.relativize(source);
                if (rel.toString().startsWith(".work")) {
                    continue;
                }
                Path dest = to.resolve(rel.toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(dest);
                } else {
                    Files.copy(source, dest);
                }
            }
        }
    }
}
