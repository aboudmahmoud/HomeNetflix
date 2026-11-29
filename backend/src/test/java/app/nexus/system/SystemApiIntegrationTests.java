package app.nexus.system;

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
        adminToken(); // ensure setup happened, so setupRequired is deterministic
        JsonNode first = http.get("/api/v1/system/info", null).body();
        JsonNode second = http.get("/api/v1/system/info", null).body();

        assertThat(first.get("serverId").asString()).matches("[0-9a-f-]{36}");
        assertThat(first.get("serverName").asString()).startsWith("Nexus");
        assertThat(first.get("version").asString()).isNotBlank();
        assertThat(first.get("setupRequired").asBoolean()).isFalse();
        assertThat(second).isEqualTo(first);
        assertThat(settings.get("server.id", String.class)).contains(first.get("serverId").asString());
    }

    @Test
    void healthIsPublicAndReportsDatabaseUp() {
        var response = http.get("/api/v1/system/health", null);

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.body().get("status").asString()).isEqualTo("UP");
        assertThat(response.body().get("database").asString()).isEqualTo("UP");
    }

    @Test
    void unknownRouteRequiresAuthenticationThenReturnsNotFound() {
        var anonymous = http.request("GET", "/api/v1/does-not-exist").header("Accept", "application/json").send();
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.header("Content-Type")).startsWith("application/problem+json");
        assertThat(anonymous.code()).isEqualTo("UNAUTHORIZED");
        assertThat(anonymous.body().get("requestId").asString()).isEqualTo(anonymous.header("X-Request-Id"));

        var authenticated = http.request("GET", "/api/v1/does-not-exist")
                .bearer(adminToken()).header("Accept", "application/json").send();
        assertThat(authenticated.status()).isEqualTo(404);
        assertThat(authenticated.code()).isEqualTo("NOT_FOUND");
    }

    @Test
    void nonApiPathsAreDeniedByDefault() {
        assertThat(http.get("/actuator", adminToken()).status()).isEqualTo(403);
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
}
