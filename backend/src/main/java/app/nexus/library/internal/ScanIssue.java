package app.nexus.library.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "scan_issues")
public class ScanIssue {

    public enum Severity { WARN, ERROR }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scan_job_id", nullable = false, updatable = false)
    private Long scanJobId;

    @Column(name = "relative_path")
    private String relativePath;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Severity severity;

    @Column(nullable = false)
    private String message;

    protected ScanIssue() {
        // JPA
    }

    public ScanIssue(Long scanJobId, String relativePath, Severity severity, String message) {
        this.scanJobId = scanJobId;
        this.relativePath = relativePath;
        this.severity = severity;
        this.message = message.length() > 500 ? message.substring(0, 500) : message;
    }

    public Long getId() { return id; }
    public String getRelativePath() { return relativePath; }
    public Severity getSeverity() { return severity; }
    public String getMessage() { return message; }
}
