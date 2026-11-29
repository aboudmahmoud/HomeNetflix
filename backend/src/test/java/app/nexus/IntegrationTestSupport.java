package app.nexus;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
 * All subclasses share one Spring context (same configuration), so they share the database; tests use unique
 * names so they never collide.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class IntegrationTestSupport {

    protected static final Path DATA_DIR;
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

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

    protected static String unique(String prefix) {
        return prefix + "-" + SEQUENCE.incrementAndGet();
    }
}
