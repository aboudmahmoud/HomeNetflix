package app.nexus.system;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import app.nexus.IntegrationTestSupport;

class SystemApiIntegrationTests extends IntegrationTestSupport {

    @Autowired
    SettingsService settings;

    @Test
    void infoIsPublicAndReturnsPersistedStableIdentity() {
        JsonNode first = http.get("/api/v1/system/info").body();
        JsonNode second = http.get("/api/v1/system/info").body();

        assertThat(first.get("serverId").asString()).matches("[0-9a-f-]{36}");
        assertThat(first.get("serverName").asString()).startsWith("Nexus");
        assertThat(first.get("version").asString()).isNotBlank();
        assertThat(second).isEqualTo(first);
        assertThat(settings.get("server.id", String.class)).contains(first.get("serverId").asString());
    }

    @Test
    void healthIsPublicAndReportsDatabaseUp() {
        var response = http.get("/api/v1/system/health");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("status").asString()).isEqualTo("UP");
        assertThat(response.body().get("database").asString()).isEqualTo("UP");
    }

    @Test
    void unknownRouteReturnsProblemNotFound() {
        var response = http.request("GET", "/api/v1/does-not-exist").header("Accept", "application/json").send();
        assertThat(response.status()).isEqualTo(404);
        assertThat(response.header("Content-Type")).startsWith("application/problem+json");
        assertThat(response.code()).isEqualTo("NOT_FOUND");
        assertThat(response.body().get("requestId").asString()).isEqualTo(response.header("X-Request-Id"));
    }

    @Test
    void nonApiPathsOnlyServeTheWebApp() {
        // Outside /api only the web app's page is served (no actuator or other endpoints), and only for reading.
        var actuator = http.get("/actuator");
        assertThat(actuator.header("Content-Type")).startsWith("text/html");
        assertThat(actuator.text()).contains("Nexus test page");
        assertThat(http.request("DELETE", "/actuator").send().status()).isEqualTo(403);
    }

    @Test
    void wellFormedClientRequestIdIsEchoed() {
        var response = http.request("GET", "/api/v1/system/health").header("X-Request-Id", "client-abc-12345").send();

        assertThat(response.header("X-Request-Id")).isEqualTo("client-abc-12345");
    }

    @Test
    void malformedClientRequestIdIsReplaced() {
        var response = http.request("GET", "/api/v1/system/health").header("X-Request-Id", "bad id <script>").send();

        assertThat(response.header("X-Request-Id")).matches("[0-9a-f-]{36}");
    }

    @Test
    void settingsRoundTripStructuredValues() {
        settings.put("test.structured", new TranscodeLimits(2, "NVENC"));
        assertThat(settings.get("test.structured", TranscodeLimits.class)).contains(new TranscodeLimits(2, "NVENC"));

        settings.put("test.structured", new TranscodeLimits(4, "QSV"));
        assertThat(settings.get("test.structured", TranscodeLimits.class)).contains(new TranscodeLimits(4, "QSV"));
        assertThat(settings.get("test.absent", String.class)).isEmpty();
    }

    record TranscodeLimits(int maxConcurrent, String hardware) {
    }

    @Test
    void webAppIsServedWithPageRoutesFallingBackToIndex() {
        for (String path : List.of("/", "/anime", "/anime?root=2&path=Naruto", "/title/12")) {
            var page = http.get(path);
            assertThat(page.status()).as(path).isEqualTo(200);
            assertThat(page.header("Content-Type")).as(path).startsWith("text/html");
            assertThat(page.text()).as(path).contains("Nexus test page");
        }
        var asset = http.get("/assets/app-test.js");
        assertThat(asset.status()).isEqualTo(200);
        assertThat(asset.header("Cache-Control")).contains("immutable");
        assertThat(http.get("/missing-logo.png").status()).isEqualTo(404);
        assertThat(http.get("/api/v1/no-such-endpoint").status()).isEqualTo(404);
        assertThat(http.post("/anime", null).status()).isEqualTo(403);
    }
}
