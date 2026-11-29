package app.nexus.common.config;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bootstrap configuration that must be known before the database is available.
 * Everything user-editable lives in the {@code server_settings} table instead.
 *
 * @param dataDir directory holding the database, caches and logs
 */
@ConfigurationProperties(prefix = "nexus")
public record NexusProperties(@DefaultValue("./data") Path dataDir) {

    public Path resolvedDataDir() {
        return dataDir.toAbsolutePath().normalize();
    }
}
