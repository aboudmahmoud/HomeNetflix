package app.nexus.library.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "media_files")
public class MediaFile {

    public enum Status { ACTIVE, MISSING }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "library_folder_id", nullable = false)
    private LibraryFolder folder;

    /** Owned by the catalog (set through {@link app.nexus.library.MediaFiles#link}); plain id to keep modules apart. */
    @Column(name = "media_item_id")
    private Long mediaItemId;

    @Column(name = "relative_path", nullable = false)
    private String relativePath;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "modified_at", nullable = false)
    private Instant modifiedAt;

    @Column(nullable = false)
    private String fingerprint;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.ACTIVE;

    @Column(name = "missing_since")
    private Instant missingSince;

    private String container;
    @Column(name = "duration_ms")
    private Long durationMs;
    private Long bitrate;
    private Integer width;
    private Integer height;
    @Column(name = "video_codec")
    private String videoCodec;
    @Column(name = "video_profile")
    private String videoProfile;
    @Column(name = "video_bit_depth")
    private Integer videoBitDepth;
    @Column(name = "hdr_format")
    private String hdrFormat;
    @Column(name = "resolution_class")
    private String resolutionClass;
    @Column(name = "version_label")
    private String versionLabel;
    @Column(name = "probe_version", nullable = false)
    private int probeVersion;
    @Column(name = "keyframes_indexed", nullable = false)
    private boolean keyframesIndexed;
    @Column(name = "added_at", nullable = false, updatable = false)
    private Instant addedAt;

    protected MediaFile() {
        // JPA
    }

    public MediaFile(LibraryFolder folder, String relativePath, long sizeBytes, Instant modifiedAt, String fingerprint,
                     Instant addedAt) {
        this.folder = folder;
        this.relativePath = relativePath;
        this.sizeBytes = sizeBytes;
        this.modifiedAt = modifiedAt;
        this.fingerprint = fingerprint;
        this.addedAt = addedAt;
    }

    public Long getId() { return id; }
    public LibraryFolder getFolder() { return folder; }
    public Long getMediaItemId() { return mediaItemId; }
    public String getRelativePath() { return relativePath; }
    public long getSizeBytes() { return sizeBytes; }
    public Instant getModifiedAt() { return modifiedAt; }
    public String getFingerprint() { return fingerprint; }
    public Status getStatus() { return status; }
    public Instant getMissingSince() { return missingSince; }
    public String getContainer() { return container; }
    public Long getDurationMs() { return durationMs; }
    public Long getBitrate() { return bitrate; }
    public Integer getWidth() { return width; }
    public Integer getHeight() { return height; }
    public String getVideoCodec() { return videoCodec; }
    public String getVideoProfile() { return videoProfile; }
    public Integer getVideoBitDepth() { return videoBitDepth; }
    public String getHdrFormat() { return hdrFormat; }
    public String getResolutionClass() { return resolutionClass; }
    public String getVersionLabel() { return versionLabel; }
    public int getProbeVersion() { return probeVersion; }
    public Instant getAddedAt() { return addedAt; }

    public void linkTo(Long mediaItemId) { this.mediaItemId = mediaItemId; }
    public void setVersionLabel(String versionLabel) { this.versionLabel = versionLabel; }

    /** File content changed on disk: record new identity and force a re-probe. */
    public void contentChanged(long sizeBytes, Instant modifiedAt, String fingerprint) {
        this.sizeBytes = sizeBytes;
        this.modifiedAt = modifiedAt;
        this.fingerprint = fingerprint;
        this.probeVersion = 0;
        markPresent();
    }

    /** Same content found at a new location (rename/move): keeps id, catalog link and watch progress. */
    public void movedTo(LibraryFolder folder, String relativePath, Instant modifiedAt) {
        this.folder = folder;
        this.relativePath = relativePath;
        this.modifiedAt = modifiedAt;
        markPresent();
    }

    public void markPresent() {
        this.status = Status.ACTIVE;
        this.missingSince = null;
    }

    public void markMissing(Instant now) {
        if (status != Status.MISSING) {
            status = Status.MISSING;
            missingSince = now;
        }
    }

    public void applyProbe(ProbeResult probe, int version) {
        this.container = probe.container();
        this.durationMs = probe.durationMs();
        this.bitrate = probe.bitrate();
        this.width = probe.width();
        this.height = probe.height();
        this.videoCodec = probe.videoCodec();
        this.videoProfile = probe.videoProfile();
        this.videoBitDepth = probe.videoBitDepth();
        this.hdrFormat = probe.hdrFormat();
        this.resolutionClass = probe.resolutionClass();
        this.probeVersion = version;
    }

    /** Records the attempt; the file keeps no container, so the next scan tries it again (it may be fixed by then). */
    public void probeFailed(int version) {
        this.probeVersion = version;
    }
}
