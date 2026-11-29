package app.nexus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

import app.nexus.IntegrationTestSupport;
import app.nexus.TestHttp;

class AdminIdentityIntegrationTests extends IntegrationTestSupport {

    @Test
    void adminEndpointsRequireAdminRole() {
        String username = unique("regular");
        createUser(username, "regular-password", "USER", null);
        String userToken = login(username, "regular-password");

        assertThat(http.get("/api/v1/admin/users", null).status()).isEqualTo(401);
        var forbidden = http.get("/api/v1/admin/users", userToken);
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(forbidden.code()).isEqualTo("FORBIDDEN");
        assertThat(http.get("/api/v1/admin/users", adminToken()).status()).isEqualTo(200);
    }

    @Test
    void usernamesAreUniqueIgnoringCase() {
        String username = unique("Dup");
        createUser(username, "dup-password", "USER", null);

        var duplicate = http.post("/api/v1/admin/users", Map.of("username", username.toLowerCase(),
                "password", "dup-password", "displayName", "Dup", "role", "USER"), adminToken());
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.code()).isEqualTo("USERNAME_TAKEN");
    }

    @Test
    void createValidatesInput() {
        var invalid = http.post("/api/v1/admin/users", Map.of("username", "x", "password", "short",
                "displayName", "", "role", "USER", "pin", "12"), adminToken());
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.code()).isEqualTo("VALIDATION_FAILED");
    }

    @Test
    void disablingUserSignsThemOutAndBlocksLogin() {
        String username = unique("disabled");
        long id = createUser(username, "disabled-password", "USER", null);
        String token = login(username, "disabled-password");

        var updated = http.patch("/api/v1/admin/users/" + id, Map.of("disabled", true), adminToken());
        assertThat(updated.status()).isEqualTo(200);
        assertThat(updated.body().get("disabled").asBoolean()).isTrue();

        assertThat(http.get("/api/v1/me", token).status()).isEqualTo(401);
        assertThat(http.post("/api/v1/auth/login", Map.of("username", username, "password", "disabled-password",
                "device", TestHttp.device("PC", "WINDOWS")), null).status()).isEqualTo(401);
    }

    @Test
    void pinCanBeSetAndRemoved() {
        long id = createUser(unique("pinned"), "pinned-password", "USER", null);

        assertThat(http.patch("/api/v1/admin/users/" + id, Map.of("pin", "4321"), adminToken())
                .body().get("hasPin").asBoolean()).isTrue();
        assertThat(http.patch("/api/v1/admin/users/" + id, Map.of("pin", ""), adminToken())
                .body().get("hasPin").asBoolean()).isFalse();
    }

    @Test
    void lastEnabledAdminCannotBeRemoved() {
        long rootId = http.get("/api/v1/me", adminToken()).body().get("user").get("id").asLong();

        var demote = http.patch("/api/v1/admin/users/" + rootId, Map.of("role", "USER"), adminToken());
        assertThat(demote.status()).isEqualTo(409);
        assertThat(demote.code()).isEqualTo("LAST_ADMIN");
        assertThat(http.delete("/api/v1/admin/users/" + rootId, adminToken()).code()).isEqualTo("LAST_ADMIN");

        long secondAdmin = createUser(unique("second-admin"), "second-admin-password", "ADMIN", null);
        assertThat(http.patch("/api/v1/admin/users/" + secondAdmin, Map.of("role", "USER"), adminToken()).status())
                .isEqualTo(200);
        assertThat(http.delete("/api/v1/admin/users/" + secondAdmin, adminToken()).status()).isEqualTo(204);
        assertThat(http.get("/api/v1/me", adminToken()).body().get("user").get("role").asString()).isEqualTo("ADMIN");
    }

    @Test
    void blockingDeviceSignsOutAndPreventsLoginFromIt() {
        String username = unique("tv-user");
        createUser(username, "tv-user-password", "USER", null);
        Map<String, Object> tv = TestHttp.device("Living room TV", "ANDROID");
        var login = http.post("/api/v1/auth/login",
                Map.of("username", username, "password", "tv-user-password", "device", tv), null);
        String token = login.body().get("accessToken").asString();
        long deviceId = login.body().get("device").get("id").asLong();

        var listed = http.get("/api/v1/admin/devices", adminToken()).body().valueStream()
                .filter(d -> d.get("id").asLong() == deviceId).findFirst().orElseThrow();
        assertThat(listed.get("name").asString()).isEqualTo("Living room TV");
        assertThat(listed.get("signedInUsers").valueStream().map(n -> n.asString())).containsExactly(username);

        var blocked = http.patch("/api/v1/admin/devices/" + deviceId, Map.of("blocked", true), adminToken());
        assertThat(blocked.status()).isEqualTo(200);
        assertThat(blocked.body().get("blocked").asBoolean()).isTrue();
        assertThat(blocked.body().get("signedInUsers").isEmpty()).isTrue();

        assertThat(http.get("/api/v1/me", token).status()).isEqualTo(401);
        var again = http.post("/api/v1/auth/login",
                Map.of("username", username, "password", "tv-user-password", "device", tv), null);
        assertThat(again.status()).isEqualTo(403);
        assertThat(again.code()).isEqualTo("DEVICE_BLOCKED");

        assertThat(http.delete("/api/v1/admin/devices/" + deviceId, adminToken()).status()).isEqualTo(204);
        assertThat(http.post("/api/v1/auth/login",
                Map.of("username", username, "password", "tv-user-password", "device", tv), null).status())
                .as("a forgotten device can register again").isEqualTo(200);
    }
}
