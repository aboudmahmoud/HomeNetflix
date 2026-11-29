package app.nexus.library.internal;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "library_folders")
public class LibraryFolder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "library_id", nullable = false, updatable = false)
    private Library library;

    /** Canonical absolute path. Server-side only; only admins ever see it. */
    @Column(nullable = false, unique = true, updatable = false)
    private String path;

    @Column(nullable = false)
    private boolean available = true;

    @Column(name = "last_available_at")
    private Instant lastAvailableAt;

    protected LibraryFolder() {
        // JPA
    }

    LibraryFolder(Library library, String path) {
        this.library = library;
        this.path = path;
    }

    public Long getId() { return id; }
    public Library getLibrary() { return library; }
    public String getPath() { return path; }
    public boolean isAvailable() { return available; }
    public Instant getLastAvailableAt() { return lastAvailableAt; }

    public void markAvailable(boolean available, Instant now) {
        this.available = available;
        if (available) {
            this.lastAvailableAt = now;
        }
    }
}
