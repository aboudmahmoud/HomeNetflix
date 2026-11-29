package app.nexus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Boots the real application on a random port against a fresh SQLite database in a temporary data directory.
 * All subclasses share one Spring context (same configuration), so they share the database: first-run setup happens
 * once ({@link #adminToken()}), and tests create uniquely named users so they never collide.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTestSupport {

    protected static final Path DATA_DIR;
    protected static final String ADMIN_USERNAME = "root-admin";
    protected static final String ADMIN_PASSWORD = "root-admin-password";
    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static volatile String adminToken;

    static {
        try {
            DATA_DIR = Files.createTempDirectory("nexus-it-");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private Environment environment;

    @Autowired
    protected JsonMapper json;

    protected TestHttp http;

    @DynamicPropertySource
    static void dataDir(DynamicPropertyRegistry registry) {
        registry.add("nexus.data-dir", DATA_DIR::toString);
    }

    @BeforeEach
    void initHttp() {
        http = new TestHttp(Integer.parseInt(environment.getRequiredProperty("local.server.port")), json);
    }

    /** Token of the first administrator, created through the real setup endpoint on first use. */
    protected synchronized String adminToken() {
        if (adminToken == null) {
            var response = http.post("/api/v1/system/setup", Map.of(
                    "username", ADMIN_USERNAME, "password", ADMIN_PASSWORD, "displayName", "Root Admin",
                    "device", TestHttp.device("Test host", "WINDOWS")), null);
            if (response.status() != 201) {
                throw new IllegalStateException("Setup failed: " + response);
            }
            adminToken = response.body().get("accessToken").asString();
        }
        return adminToken;
    }

    protected static String unique(String prefix) {
        return prefix + "-" + SEQUENCE.incrementAndGet();
    }

    /** Creates a user via the admin API and returns its id. */
    protected long createUser(String username, String password, String role, String pin) {
        var body = new java.util.HashMap<String, Object>(Map.of(
                "username", username, "password", password, "displayName", username, "role", role));
        if (pin != null) {
            body.put("pin", pin);
        }
        var response = http.post("/api/v1/admin/users", body, adminToken());
        if (response.status() != 201) {
            throw new IllegalStateException("Create user failed: " + response);
        }
        return response.body().get("id").asLong();
    }

    /** Signs in on a new device and returns the access token. */
    protected String login(String username, String password) {
        var response = http.post("/api/v1/auth/login", Map.of(
                "username", username, "password", password, "device", TestHttp.device("Phone", "ANDROID")), null);
        if (response.status() != 200) {
            throw new IllegalStateException("Login failed: " + response);
        }
        return response.body().get("accessToken").asString();
    }
}
