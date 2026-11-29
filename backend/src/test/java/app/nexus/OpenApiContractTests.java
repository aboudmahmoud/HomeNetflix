package app.nexus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Keeps {@code shared/api/openapi.json} (the contract consumed by web, desktop and mobile) in sync with the code.
 * Fails on drift; run {@code ./gradlew test -PupdateOpenApi} to accept an intentional API change.
 */
class OpenApiContractTests extends IntegrationTestSupport {

    @Test
    void committedContractMatchesGeneratedSpec() throws IOException {
        JsonNode generated = http.get("/api/v1/openapi.json").body();
        assertThat(generated.path("info").path("title").asString()).isEqualTo("NEXUS API");
        assertThat(generated.path("paths").has("/api/v1/system/info")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/home")).isTrue();
        assertThat(generated.path("paths").has("/api/v1/auth/login")).isFalse();

        Path contractFile = Path.of(System.getProperty("nexus.openapi.file", "../shared/api/openapi.json"));
        boolean update = Boolean.parseBoolean(System.getProperty("nexus.openapi.update", "false"));

        if (update || Files.notExists(contractFile)) {
            Files.createDirectories(contractFile.getParent());
            String pretty = json.writerWithDefaultPrettyPrinter().writeValueAsString(generated);
            Files.writeString(contractFile, pretty + System.lineSeparator(), StandardCharsets.UTF_8);
            return;
        }

        JsonNode committed = json.readTree(Files.readString(contractFile, StandardCharsets.UTF_8));
        assertThat(generated)
                .as("API changed but %s was not updated. Run ./gradlew test -PupdateOpenApi and commit the result.",
                        contractFile)
                .isEqualTo(committed);
    }
}
