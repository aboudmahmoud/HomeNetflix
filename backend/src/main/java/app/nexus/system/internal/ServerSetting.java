package app.nexus.system.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "server_settings")
public class ServerSetting {

    @Id
    @Column(name = "setting_key", nullable = false, updatable = false)
    private String key;

    @Column(name = "value_json", nullable = false)
    private String valueJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ServerSetting() {
        // JPA
    }

    public ServerSetting(String key, String valueJson, Instant updatedAt) {
        this.key = key;
        this.valueJson = valueJson;
        this.updatedAt = updatedAt;
    }

    public String getKey() {
        return key;
    }

    public String getValueJson() {
        return valueJson;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void update(String valueJson, Instant updatedAt) {
        this.valueJson = valueJson;
        this.updatedAt = updatedAt;
    }
}
