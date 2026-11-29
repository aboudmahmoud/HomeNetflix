package app.nexus.library.internal;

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
@Table(name = "scan_jobs")
public class ScanJob {

    public enum Trigger { MANUAL, SCHEDULED, WATCHER, STARTUP }
    public enum Status { QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED }
    public enum Phase { WALKING, PROBING, IDENTIFYING }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "library_id")
    private Long libraryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Trigger trigger;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.QUEUED;

    @Enumerated(EnumType.STRING)
    private Phase phase;

    @Column(name = "files_total", nullable = false)
    private int filesTotal;
    @Column(name = "files_done", nullable = false)
    private int filesDone;
    @Column(name = "files_added", nullable = false)
    private int filesAdded;
    @Column(name = "files_updated", nullable = false)
    private int filesUpdated;
    @Column(name = "files_removed", nullable = false)
    private int filesRemoved;
    @Column(name = "error_count", nullable = false)
    private int errorCount;
    @Column(name = "started_at")
    private Instant startedAt;
    @Column(name = "finished_at")
    private Instant finishedAt;

    protected ScanJob() {
        // JPA
    }

    public ScanJob(Long libraryId, Trigger trigger) {
        this.libraryId = libraryId;
        this.trigger = trigger;
    }

    public Long getId() { return id; }
    public Long getLibraryId() { return libraryId; }
    public Trigger getTrigger() { return trigger; }
    public Status getStatus() { return status; }
    public Phase getPhase() { return phase; }
    public int getFilesTotal() { return filesTotal; }
    public int getFilesDone() { return filesDone; }
    public int getFilesAdded() { return filesAdded; }
    public int getFilesUpdated() { return filesUpdated; }
    public int getFilesRemoved() { return filesRemoved; }
    public int getErrorCount() { return errorCount; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }

    void start(Instant now) { status = Status.RUNNING; startedAt = now; }
    void finish(Status status, Instant now) { this.status = status; this.finishedAt = now; this.phase = null; }
    void progress(Phase phase, int done, int total) { this.phase = phase; this.filesDone = done; this.filesTotal = total; }
    void counts(int added, int updated, int removed, int errors) {
        this.filesAdded = added; this.filesUpdated = updated; this.filesRemoved = removed; this.errorCount = errors;
    }
}
