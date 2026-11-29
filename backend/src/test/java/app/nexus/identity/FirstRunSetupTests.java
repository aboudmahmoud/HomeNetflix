package app.nexus.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.TestHttp;

/** Runs against its own empty database (separate Spring context) so the "no users yet" state is observable. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FirstRunSetupTests {

    @DynamicPropertySource
    static void freshDataDir(DynamicPropertyRegistry registry) throws IOException {
        String dir = Files.createTempDirectory("nexus-setup-").toString();
        registry.add("nexus.data-dir", () -> dir);
    }

    @Autowired
    Environment environment;

    @Autowired
    JsonMapper json;

    @Test
    void setupCreatesFirstAdminExactlyOnce() {
        TestHttp http = new TestHttp(Integer.parseInt(environment.getRequiredProperty("local.server.port")), json);

        assertThat(http.get("/api/v1/system/info", null).body().get("setupRequired").asBoolean()).isTrue();
        assertThat(http.get("/api/v1/me", null).status()).isEqualTo(401);

        var invalid = http.post("/api/v1/system/setup", Map.of(
                "username", "owner", "password", "short", "displayName", "Owner",
                "device", TestHttp.device("Host", "WINDOWS")), null);
        assertThat(invalid.status()).isEqualTo(400);
        assertThat(invalid.code()).isEqualTo("VALIDATION_FAILED");

        var setup = http.post("/api/v1/system/setup", Map.of(
                "username", "owner", "password", "correct horse battery", "displayName", "Owner",
                "serverName", "Living Room Server", "device", TestHttp.device("Host", "WINDOWS")), null);
        assertThat(setup.status()).as(setup.toString()).isEqualTo(201);
        assertThat(setup.body().get("user").get("role").asString()).isEqualTo("ADMIN");
        String token = setup.body().get("accessToken").asString();
        assertThat(token).startsWith("nxs_");

        var info = http.get("/api/v1/system/info", null).body();
        assertThat(info.get("setupRequired").asBoolean()).isFalse();
        assertThat(info.get("serverName").asString()).isEqualTo("Living Room Server");
        assertThat(http.get("/api/v1/me", token).body().get("user").get("username").asString()).isEqualTo("owner");

        var again = http.post("/api/v1/system/setup", Map.of(
                "username", "intruder", "password", "intruder-password", "displayName", "Intruder",
                "device", TestHttp.device("Laptop", "WEB")), null);
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.code()).isEqualTo("SETUP_ALREADY_COMPLETED");
    }
}
