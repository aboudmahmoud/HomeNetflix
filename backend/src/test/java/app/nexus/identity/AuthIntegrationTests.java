package app.nexus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import app.nexus.IntegrationTestSupport;
import app.nexus.TestHttp;

class AuthIntegrationTests extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void loginIssuesTokenAndMeReturnsProfileAndDevice() {
        String username = unique("viewer");
        createUser(username, "viewer-password", "USER", null);

        var login = http.post("/api/v1/auth/login", Map.of("username", username.toUpperCase(),
                "password", "viewer-password", "device", TestHttp.device("Pixel", "ANDROID")), null);
        assertThat(login.status()).as(login.toString()).isEqualTo(200);
        String token = login.body().get("accessToken").asString();

        var me = http.get("/api/v1/me", token).body();
        assertThat(me.get("user").get("username").asString()).isEqualTo(username);
        assertThat(me.get("user").get("role").asString()).isEqualTo("USER");
        assertThat(me.get("device").get("name").asString()).isEqualTo("Pixel");
        assertThat(me.get("device").get("platform").asString()).isEqualTo("ANDROID");
        assertThat(me.get("user").has("passwordHash")).isFalse();
    }

    @Test
    void wrongPasswordAndUnknownUserAreIndistinguishable() {
        String username = unique("victim");
        createUser(username, "victim-password", "USER", null);

        var wrongPassword = http.post("/api/v1/auth/login", Map.of("username", username, "password", "nope-nope",
                "device", TestHttp.device("PC", "WINDOWS")), null);
        var unknownUser = http.post("/api/v1/auth/login", Map.of("username", unique("ghost"), "password", "nope-nope",
                "device", TestHttp.device("PC", "WINDOWS")), null);

        assertThat(wrongPassword.status()).isEqualTo(401);
        assertThat(unknownUser.status()).isEqualTo(401);
        assertThat(wrongPassword.code()).isEqualTo("INVALID_CREDENTIALS");
        assertThat(unknownUser.body().get("detail")).isEqualTo(wrongPassword.body().get("detail"));
    }

    @Test
    void repeatedFailuresAreThrottledPerAccount() {
        String username = unique("bruteforced");
        createUser(username, "real-password", "USER", null);
        // Guess until the throttle engages (after 5 failures each attempt must wait 1, 2, 4... seconds).
        int failures = 0;
        boolean throttledWhileGuessing = false;
        for (int i = 0; i < 12 && !throttledWhileGuessing; i++) {
            int status = http.post("/api/v1/auth/login", Map.of("username", username, "password", "guess-" + i,
                    "device", TestHttp.device("PC", "WINDOWS")), null).status();
            assertThat(status).isIn(401, 429);
            if (status == 401) {
                failures++;
            } else {
                throttledWhileGuessing = true;
            }
        }
        assertThat(throttledWhileGuessing).isTrue();
        assertThat(failures).isGreaterThanOrEqualTo(5);

        var throttled = http.post("/api/v1/auth/login", Map.of("username", username, "password", "real-password",
                "device", TestHttp.device("PC", "WINDOWS")), null);
        assertThat(throttled.status()).isEqualTo(429);
        assertThat(throttled.code()).isEqualTo("TOO_MANY_REQUESTS");
        assertThat(Integer.parseInt(throttled.header("Retry-After"))).isPositive();

        // Other accounts are unaffected (loopback is exempt from the per-IP limit).
        String other = unique("bystander");
        createUser(other, "bystander-password", "USER", null);
        assertThat(login(other, "bystander-password")).isNotBlank();
    }

    @Test
    void logoutRevokesToken() {
        String username = unique("leaver");
        createUser(username, "leaver-password", "USER", null);
        String token = login(username, "leaver-password");

        assertThat(http.post("/api/v1/auth/logout", null, token).status()).isEqualTo(204);
        assertThat(http.get("/api/v1/me", token).status()).isEqualTo(401);
    }

    @Test
    void expiredTokenIsRejected() {
        String username = unique("sleeper");
        createUser(username, "sleeper-password", "USER", null);
        String token = login(username, "sleeper-password");
        assertThat(http.get("/api/v1/me", token).status()).isEqualTo(200);

        jdbc.update("""
                UPDATE access_tokens SET expires_at = '2000-01-01T00:00:00.000Z'
                WHERE user_id = (SELECT id FROM users WHERE username = ?)""", username);

        assertThat(http.get("/api/v1/me", token).status()).isEqualTo(401);
    }

    @Test
    void tokensAreStoredOnlyAsHashes() {
        String username = unique("hashed");
        createUser(username, "hashed-password", "USER", null);
        String token = login(username, "hashed-password");

        Integer plaintextMatches = jdbc.queryForObject(
                "SELECT COUNT(*) FROM access_tokens WHERE token_hash = ?", Integer.class, token);
        String storedPassword = jdbc.queryForObject(
                "SELECT password_hash FROM users WHERE username = ?", String.class, username);

        assertThat(plaintextMatches).isZero();
        assertThat(storedPassword).startsWith("$argon2id$");
    }

    @Test
    void webLoginUsesHttpOnlyCookieAndRequiresCsrfHeaderForWrites() {
        String username = unique("browser");
        createUser(username, "browser-password", "USER", null);

        var login = http.post("/api/v1/auth/login", Map.of("username", username, "password", "browser-password",
                "device", TestHttp.device("Chrome", "WEB")), null);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.body().get("accessToken").isNull()).isTrue();
        String setCookie = login.header("Set-Cookie");
        assertThat(setCookie).contains("nexus_session=nxs_").contains("HttpOnly").contains("SameSite=Strict");
        String cookie = setCookie.substring(0, setCookie.indexOf(';'));

        var me = http.request("GET", "/api/v1/me").header("Cookie", cookie).send();
        assertThat(me.status()).isEqualTo(200);

        var forged = http.request("POST", "/api/v1/auth/logout").header("Cookie", cookie).send();
        assertThat(forged.status()).isEqualTo(403);
        assertThat(forged.code()).isEqualTo("CSRF_HEADER_MISSING");

        var logout = http.request("POST", "/api/v1/auth/logout").header("Cookie", cookie)
                .header("X-Requested-With", "nexus").send();
        assertThat(logout.status()).isEqualTo(204);
        assertThat(logout.header("Set-Cookie")).contains("Max-Age=0");
        assertThat(http.request("GET", "/api/v1/me").header("Cookie", cookie).send().status()).isEqualTo(401);
    }

    @Test
    void profileSwitchRequiresPinAndReplacesToken() {
        String parent = unique("parent");
        String kid = unique("kid");
        createUser(parent, "parent-password", "USER", null);
        long kidId = createUser(kid, "kid-password-long", "USER", "1234");
        String parentToken = login(parent, "parent-password");

        var profiles = http.get("/api/v1/auth/profiles", parentToken).body();
        assertThat(profiles.findValuesAsString("displayName")).contains(parent, kid);

        var wrongPin = http.post("/api/v1/auth/switch-profile", Map.of("userId", kidId, "pin", "9999"), parentToken);
        assertThat(wrongPin.status()).isEqualTo(401);
        assertThat(wrongPin.code()).isEqualTo("INVALID_PIN");

        var switched = http.post("/api/v1/auth/switch-profile", Map.of("userId", kidId, "pin", "1234"), parentToken);
        assertThat(switched.status()).as(switched.toString()).isEqualTo(200);
        String kidToken = switched.body().get("accessToken").asString();

        assertThat(http.get("/api/v1/me", kidToken).body().get("user").get("username").asString()).isEqualTo(kid);
        assertThat(http.get("/api/v1/me", parentToken).status()).as("previous profile signed out").isEqualTo(401);
        assertThat(http.get("/api/v1/admin/users", kidToken).status()).isEqualTo(403);
    }

    @Test
    void adminProfileWithoutPinCannotBeQuickSwitchedTo() {
        String username = unique("sneaky");
        createUser(username, "sneaky-password", "USER", null);
        String token = login(username, "sneaky-password");
        long rootAdminId = http.get("/api/v1/me", adminToken()).body().get("user").get("id").asLong();

        var profile = http.get("/api/v1/auth/profiles", token).body().valueStream()
                .filter(p -> p.get("id").asLong() == rootAdminId).findFirst().orElseThrow();
        assertThat(profile.get("requiresPassword").asBoolean()).isTrue();

        var attempt = http.post("/api/v1/auth/switch-profile", Map.of("userId", rootAdminId), token);
        assertThat(attempt.status()).isEqualTo(403);
        assertThat(attempt.code()).isEqualTo("PROFILE_SWITCH_NOT_ALLOWED");
    }

    @Test
    void changingPasswordSignsOutOtherDevicesOnly() {
        String username = unique("rotator");
        createUser(username, "old-password-1", "USER", null);
        String current = login(username, "old-password-1");
        String otherDevice = login(username, "old-password-1");

        var wrong = http.post("/api/v1/me/password",
                Map.of("currentPassword", "not-it-at-all", "newPassword", "new-password-2"), current);
        assertThat(wrong.status()).isEqualTo(401);

        var changed = http.post("/api/v1/me/password",
                Map.of("currentPassword", "old-password-1", "newPassword", "new-password-2"), current);
        assertThat(changed.status()).isEqualTo(204);

        assertThat(http.get("/api/v1/me", current).status()).isEqualTo(200);
        assertThat(http.get("/api/v1/me", otherDevice).status()).isEqualTo(401);
        assertThat(login(username, "new-password-2")).isNotBlank();
    }
}
