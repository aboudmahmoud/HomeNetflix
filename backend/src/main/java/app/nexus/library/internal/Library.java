package app.nexus.library.internal;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;

import app.nexus.library.Category;
import app.nexus.library.ContentType;

@Entity
@Table(name = "libraries")
public class Library {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "content_type", nullable = false)
    private ContentType contentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "default_category")
    private Category defaultCategory;

    @Column(name = "metadata_language", nullable = false)
    private String metadataLanguage = "en-US";

    @Column(name = "metadata_enabled", nullable = false)
    private boolean metadataEnabled = true;

    @Column(name = "watch_enabled", nullable = false)
    private boolean watchEnabled = true;

    @Column(name = "scan_interval_minutes")
    private Integer scanIntervalMinutes;

    @Column(name = "last_scan_at")
    private Instant lastScanAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "library", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("path")
    private List<LibraryFolder> folders = new ArrayList<>();

    protected Library() {
        // JPA
    }

    public Library(String name, ContentType contentType, Instant createdAt) {
        this.name = name;
        this.contentType = contentType;
        this.createdAt = createdAt;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public ContentType getContentType() { return contentType; }
    public Category getDefaultCategory() { return defaultCategory; }
    public Integer getScanIntervalMinutes() { return scanIntervalMinutes; }
    public Instant getLastScanAt() { return lastScanAt; }
    public Instant getCreatedAt() { return createdAt; }
    public List<LibraryFolder> getFolders() { return folders; }

    public void setName(String name) { this.name = name; }
    public void setDefaultCategory(Category defaultCategory) { this.defaultCategory = defaultCategory; }
    public void setScanIntervalMinutes(Integer scanIntervalMinutes) { this.scanIntervalMinutes = scanIntervalMinutes; }
    public void setLastScanAt(Instant lastScanAt) { this.lastScanAt = lastScanAt; }

    public LibraryFolder addFolder(String canonicalPath) {
        LibraryFolder folder = new LibraryFolder(this, canonicalPath);
        folders.add(folder);
        return folder;
    }

    /** Category for titles in this library, or {@code null} for MIXED libraries without an explicit default. */
    public Category effectiveCategory() {
        if (defaultCategory != null) {
            return defaultCategory;
        }
        return switch (contentType) {
            case MOVIES -> Category.MOVIE;
            case SHOWS -> Category.TV;
            case ANIME -> Category.ANIME;
            case MIXED -> null;
        };
    }
}
