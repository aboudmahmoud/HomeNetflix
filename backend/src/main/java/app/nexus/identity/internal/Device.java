package app.nexus.identity.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "devices")
public class Device {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "device_uuid", nullable = false, unique = true, updatable = false)
    private String deviceUuid;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Platform platform;

    @Column(name = "app_version")
    private String appVersion;

    @Column(name = "last_ip")
    private String lastIp;

    @Column(name = "last_seen_at")
    private Instant lastSeenAt;

    @Column(nullable = false)
    private boolean blocked;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Device() {
        // JPA
    }

    public Device(String deviceUuid, String name, Platform platform, Instant createdAt) {
        this.deviceUuid = deviceUuid;
        this.name = name;
        this.platform = platform;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getDeviceUuid() { return deviceUuid; }
    public String getName() { return name; }
    public Platform getPlatform() { return platform; }
    public String getAppVersion() { return appVersion; }
    public String getLastIp() { return lastIp; }
    public Instant getLastSeenAt() { return lastSeenAt; }
    public boolean isBlocked() { return blocked; }
    public Instant getCreatedAt() { return createdAt; }

    public void setName(String name) { this.name = name; }
    public void setPlatform(Platform platform) { this.platform = platform; }
    public void setAppVersion(String appVersion) { this.appVersion = appVersion; }
    public void setBlocked(boolean blocked) { this.blocked = blocked; }

    public void seen(String ip, Instant at) {
        this.lastIp = ip;
        this.lastSeenAt = at;
    }
}
