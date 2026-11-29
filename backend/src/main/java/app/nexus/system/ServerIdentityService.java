package app.nexus.system;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

import org.springframework.boot.info.BuildProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Stable identity of this server installation. Clients key saved servers by {@link ServerIdentity#serverId()}
 * (not by IP), so it must survive restarts and DHCP address changes; it is generated once and persisted.
 */
@Service
public class ServerIdentityService {

    static final String SERVER_ID_KEY = "server.id";
    static final String SERVER_NAME_KEY = "server.name";

    private final SettingsService settings;
    private final String version;
    private volatile ServerIdentity cached;

    ServerIdentityService(SettingsService settings, ObjectProvider<BuildProperties> buildProperties) {
        this.settings = settings;
        BuildProperties build = buildProperties.getIfAvailable();
        this.version = build != null ? build.getVersion() : "dev";
    }

    public ServerIdentity identity() {
        ServerIdentity identity = cached;
        if (identity == null) {
            synchronized (this) {
                identity = cached;
                if (identity == null) {
                    String id = settings.getOrInitialize(SERVER_ID_KEY, String.class, UUID.randomUUID().toString());
                    String name = settings.getOrInitialize(SERVER_NAME_KEY, String.class, defaultServerName());
                    identity = new ServerIdentity(id, name, version);
                    cached = identity;
                }
            }
        }
        return identity;
    }

    public void rename(String newName) {
        settings.put(SERVER_NAME_KEY, newName);
        cached = null;
    }

    private static String defaultServerName() {
        String computerName = System.getenv("COMPUTERNAME");
        if (computerName != null && !computerName.isBlank()) {
            return "Nexus on " + computerName;
        }
        try {
            return "Nexus on " + InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "Nexus";
        }
    }

    public record ServerIdentity(String serverId, String serverName, String version) {
    }
}
