package app.nexus.library.internal;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.annotation.PreDestroy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.library.LibraryScanHandler;

/**
 * Runs library scans on a single background thread (one scan at a time keeps SQLite to one heavy writer and disks
 * from thrashing). Phases: WALKING (find files, diff against the database, detect moves and missing files),
 * PROBING (ffprobe, a few files in parallel), IDENTIFYING (the catalog links files to titles).
 *
 * <p>Safety rules: a folder that is not reachable (unplugged drive, offline share) is skipped and nothing in it is
 * marked missing; missing files are kept for {@link #MISSING_GRACE} so watch progress survives a temporary removal.
 */
@Service
public class ScanService {

    private static final Logger log = LoggerFactory.getLogger(ScanService.class);

    static final Duration MISSING_GRACE = Duration.ofDays(30);
    static final int BATCH = 200;
    static final int PROBE_PARALLELISM = 4;
    static final Set<String> VIDEO_EXTENSIONS = Set.of("mkv", "mk3d", "mp4", "m4v", "avi", "mov", "webm", "wmv",
            "ts", "m2ts", "mts", "mpg", "mpeg", "flv", "ogv", "3gp", "divx", "vob");
    static final Set<String> SKIPPED_DIRECTORIES = Set.of("sample", "samples", "extras", "featurettes", "trailers",
            "behind the scenes", "deleted scenes", "interviews", "$recycle.bin", "system volume information", "@eadir",
            ".nexus");

    private final LibraryRepository libraries;
    private final LibraryFolderRepository folderRepository;
    private final MediaFileRepository files;
    private final MediaStreamRepository streams;
    private final ScanJobRepository jobs;
    private final ScanIssueRepository issues;
    private final ProbeService probe;
    private final ObjectProvider<LibraryScanHandler> handlers;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(Thread.ofPlatform().name("nexus-scan").daemon().factory());
    private final Map<Long, Boolean> cancelled = new ConcurrentHashMap<>();

    ScanService(LibraryRepository libraries, LibraryFolderRepository folderRepository, MediaFileRepository files,
                MediaStreamRepository streams,
                ScanJobRepository jobs, ScanIssueRepository issues, ProbeService probe,
                ObjectProvider<LibraryScanHandler> handlers, PlatformTransactionManager transactionManager, Clock clock) {
        this.libraries = libraries;
        this.folderRepository = folderRepository;
        this.files = files;
        this.streams = streams;
        this.jobs = jobs;
        this.issues = issues;
        this.probe = probe;
        this.handlers = handlers;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Jobs left QUEUED/RUNNING by a previous process (crash, restart) can never finish: mark them failed. */
    @EventListener(ApplicationReadyEvent.class)
    void failInterruptedJobs() {
        tx.executeWithoutResult(s -> jobs.findByStatusIn(EnumSet.of(ScanJob.Status.QUEUED, ScanJob.Status.RUNNING))
                .forEach(job -> job.finish(ScanJob.Status.FAILED, clock.instant())));
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** Queues a scan; if one is already queued or running for the library, returns that job instead. */
    public ScanJob queue(long libraryId, ScanJob.Trigger trigger) {
        ScanJob job = tx.execute(s -> {
            if (!libraries.existsById(libraryId)) {
                throw new ApiException(ErrorCode.NOT_FOUND, "Library not found.");
            }
            Optional<ScanJob> active = jobs.findByStatusIn(EnumSet.of(ScanJob.Status.QUEUED, ScanJob.Status.RUNNING))
                    .stream().filter(j -> j.getLibraryId() != null && j.getLibraryId() == libraryId).findFirst();
            return active.orElseGet(() -> jobs.save(new ScanJob(libraryId, trigger)));
        });
        if (job.getStatus() == ScanJob.Status.QUEUED && job.getStartedAt() == null) {
            long jobId = job.getId();
            executor.submit(() -> run(jobId));
        }
        return job;
    }

    public void cancel(long jobId) {
        ScanJob job = jobs.findById(jobId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Scan job not found."));
        if (job.getStatus() == ScanJob.Status.QUEUED || job.getStatus() == ScanJob.Status.RUNNING) {
            cancelled.put(jobId, Boolean.TRUE);
        }
    }

    public List<ScanJob> recent(int limit) {
        return jobs.findAllByOrderByIdDesc(PageRequest.of(0, limit));
    }

    public List<ScanIssue> issues(long jobId, int limit) {
        return issues.findByScanJobIdOrderByIdAsc(jobId, PageRequest.of(0, limit));
    }

    // ------------------------------------------------------------------ the scan itself

    private record FolderRef(long id, Path root) {
    }

    private record Found(Path path, String relativePath, long size, Instant modifiedAt) {
    }

    private final class Context {
        final long jobId;
        final long libraryId;
        int added;
        int updated;
        int removed;
        final AtomicInteger errors = new AtomicInteger();
        Instant lastProgressWrite = Instant.EPOCH;

        Context(long jobId, long libraryId) {
            this.jobId = jobId;
            this.libraryId = libraryId;
        }

        void issue(String relativePath, ScanIssue.Severity severity, String message) {
            if (severity == ScanIssue.Severity.ERROR) {
                errors.incrementAndGet();
            }
            tx.executeWithoutResult(s -> issues.save(new ScanIssue(jobId, relativePath, severity, message)));
        }

        void progress(ScanJob.Phase phase, int done, int total, boolean force) {
            Instant now = clock.instant();
            if (!force && Duration.between(lastProgressWrite, now).toMillis() < 500) {
                return;
            }
            lastProgressWrite = now;
            tx.executeWithoutResult(s -> jobs.findById(jobId).ifPresent(job -> {
                job.progress(phase, done, total);
                job.counts(added, updated, removed, errors.get());
            }));
        }

        boolean isCancelled() {
            return cancelled.containsKey(jobId);
        }
    }

    private void run(long jobId) {
        ScanJob job = tx.execute(s -> {
            ScanJob j = jobs.findById(jobId).orElseThrow();
            j.start(clock.instant());
            return j;
        });
        Context ctx = new Context(jobId, job.getLibraryId());
        log.info("Scan {} started for library {}", jobId, ctx.libraryId);
        ScanJob.Status outcome = ScanJob.Status.COMPLETED;
        try {
            walkAndDiff(ctx);
            if (!ctx.isCancelled()) {
                probeAll(ctx);
            }
            if (!ctx.isCancelled()) {
                ctx.progress(ScanJob.Phase.IDENTIFYING, 0, 0, true);
                for (LibraryScanHandler handler : handlers) {
                    handler.afterScan(ctx.libraryId);
                }
            }
            if (ctx.isCancelled()) {
                outcome = ScanJob.Status.CANCELLED;
            }
        } catch (RuntimeException e) {
            log.error("Scan {} failed", jobId, e);
            ctx.issue(null, ScanIssue.Severity.ERROR, "Scan failed: " + e.getMessage());
            outcome = ScanJob.Status.FAILED;
        } finally {
            cancelled.remove(jobId);
            ScanJob.Status finalStatus = outcome;
            Instant now = clock.instant();
            tx.executeWithoutResult(s -> {
                jobs.findById(jobId).ifPresent(j -> {
                    j.counts(ctx.added, ctx.updated, ctx.removed, ctx.errors.get());
                    j.finish(finalStatus, now);
                });
                libraries.findById(ctx.libraryId).ifPresent(l -> l.setLastScanAt(now));
            });
            log.info("Scan {} {}: {} added, {} updated, {} missing, {} errors", jobId, finalStatus,
                    ctx.added, ctx.updated, ctx.removed, ctx.errors.get());
        }
    }

    private void walkAndDiff(Context ctx) {
        Instant now = clock.instant();
        List<FolderRef> folders = tx.execute(s -> {
            files.deleteMissingBefore(ctx.libraryId, now.minus(MISSING_GRACE));
            return libraries.findById(ctx.libraryId).orElseThrow().getFolders().stream()
                    .map(f -> new FolderRef(f.getId(), Path.of(f.getPath()))).toList();
        });

        // Pass 1: walk every folder, update known files, mark vanished ones missing.
        Map<FolderRef, List<Found>> newFiles = new HashMap<>();
        int walked = 0;
        for (FolderRef folder : folders) {
            if (ctx.isCancelled()) {
                return;
            }
            boolean available = Files.isDirectory(folder.root());
            tx.executeWithoutResult(s -> libraryFolder(folder.id()).markAvailable(available, now));
            if (!available) {
                ctx.issue(folder.root().toString(), ScanIssue.Severity.WARN,
                        "Folder is not reachable (drive unplugged or share offline). Skipped; nothing was removed.");
                continue;
            }
            Map<String, Found> found = walk(folder.root(), ctx);
            walked += found.size();
            ctx.progress(ScanJob.Phase.WALKING, walked, 0, false);
            newFiles.put(folder, diffKnown(folder, found, ctx));
        }

        // Pass 2: new paths. A new path whose content matches a missing file is a move/rename, not a new file.
        int total = newFiles.values().stream().mapToInt(List::size).sum();
        int done = 0;
        for (Map.Entry<FolderRef, List<Found>> entry : newFiles.entrySet()) {
            List<Found> list = entry.getValue();
            for (int i = 0; i < list.size(); i += BATCH) {
                if (ctx.isCancelled()) {
                    return;
                }
                List<Found> batch = list.subList(i, Math.min(list.size(), i + BATCH));
                List<String[]> fingerprints = new ArrayList<>();
                for (Found f : batch) {
                    try {
                        fingerprints.add(new String[]{Fingerprint.of(f.path(), f.size())});
                    } catch (IOException e) {
                        fingerprints.add(null);
                        ctx.issue(f.relativePath(), ScanIssue.Severity.ERROR, "Cannot read file: " + e.getMessage());
                    }
                }
                tx.executeWithoutResult(s -> {
                    LibraryFolder folder = libraryFolder(entry.getKey().id());
                    for (int k = 0; k < batch.size(); k++) {
                        Found f = batch.get(k);
                        if (fingerprints.get(k) == null) {
                            continue;
                        }
                        String fp = fingerprints.get(k)[0];
                        List<MediaFile> moved = files.findMissingByFingerprint(ctx.libraryId, fp, f.size());
                        if (!moved.isEmpty()) {
                            moved.getFirst().movedTo(folder, f.relativePath(), f.modifiedAt());
                            ctx.updated++;
                            ctx.removed = Math.max(0, ctx.removed - 1);
                        } else {
                            files.save(new MediaFile(folder, f.relativePath(), f.size(), f.modifiedAt(), fp, clock.instant()));
                            ctx.added++;
                        }
                    }
                });
                done += batch.size();
                ctx.progress(ScanJob.Phase.WALKING, done, total, false);
            }
        }
        ctx.progress(ScanJob.Phase.WALKING, total, total, true);
    }

    /** Updates files already in the database; returns the paths that are new. */
    private List<Found> diffKnown(FolderRef folderRef, Map<String, Found> found, Context ctx) {
        Instant now = clock.instant();
        List<Found> unknown = new ArrayList<>();
        Map<String, Found> remaining = new HashMap<>(found);
        tx.executeWithoutResult(s -> {
            LibraryFolder folder = libraryFolder(folderRef.id());
            for (MediaFile existing : files.findByFolder(folder)) {
                Found f = remaining.remove(existing.getRelativePath());
                if (f == null) {
                    if (existing.getStatus() == MediaFile.Status.ACTIVE) {
                        existing.markMissing(now);
                        ctx.removed++;
                    }
                } else if (existing.getSizeBytes() != f.size() || !existing.getModifiedAt().equals(f.modifiedAt())) {
                    try {
                        existing.contentChanged(f.size(), f.modifiedAt(), Fingerprint.of(f.path(), f.size()));
                        ctx.updated++;
                    } catch (IOException e) {
                        ctx.errors.incrementAndGet();
                    }
                } else if (existing.getStatus() == MediaFile.Status.MISSING) {
                    existing.markPresent();
                    ctx.updated++;
                }
            }
        });
        unknown.addAll(remaining.values());
        unknown.sort((a, b) -> a.relativePath().compareToIgnoreCase(b.relativePath()));
        return unknown;
    }

    private Map<String, Found> walk(Path root, Context ctx) {
        Map<String, Found> result = new HashMap<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (ctx.isCancelled()) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (!dir.equals(root) && isSkippedDirectory(dir)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString();
                    if (attrs.isRegularFile() && attrs.size() > 0 && !name.startsWith(".")
                            && VIDEO_EXTENSIONS.contains(extension(name))) {
                        String rel = root.relativize(file).toString();
                        Instant mtime = attrs.lastModifiedTime().toInstant().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
                        result.put(rel, new Found(file, rel, attrs.size(), mtime));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException e) {
                    ctx.issue(root.relativize(file).toString(), ScanIssue.Severity.WARN, "Not readable: " + e.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            ctx.issue(root.toString(), ScanIssue.Severity.ERROR, "Folder walk failed: " + e.getMessage());
        }
        return result;
    }

    private static boolean isSkippedDirectory(Path dir) {
        String name = dir.getFileName().toString();
        if (name.startsWith(".") || SKIPPED_DIRECTORIES.contains(name.toLowerCase(Locale.ROOT))) {
            return true;
        }
        try {
            DosFileAttributes dos = Files.readAttributes(dir, DosFileAttributes.class);
            return dos.isHidden() || dos.isSystem();
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }

    private void probeAll(Context ctx) {
        List<Long> ids = files.findIdsNeedingProbe(ctx.libraryId, ProbeService.PROBE_VERSION);
        if (ids.isEmpty()) {
            return;
        }
        if (!probe.available()) {
            ctx.issue(null, ScanIssue.Severity.WARN,
                    "FFprobe was not found, so " + ids.size() + " file(s) could not be analysed (duration, codecs, "
                            + "tracks). Install FFmpeg and scan again.");
            return;
        }
        AtomicInteger done = new AtomicInteger();
        Semaphore permits = new Semaphore(PROBE_PARALLELISM);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long id : ids) {
                if (ctx.isCancelled()) {
                    break;
                }
                permits.acquireUninterruptibly();
                pool.submit(() -> {
                    try {
                        probeOne(id, ctx);
                    } finally {
                        permits.release();
                        int n = done.incrementAndGet();
                        synchronized (ctx) {
                            ctx.progress(ScanJob.Phase.PROBING, n, ids.size(), n == ids.size());
                        }
                    }
                });
            }
        }
    }

    private void probeOne(long fileId, Context ctx) {
        record Target(Path file, Path root, String relativePath) {
        }
        Target target = tx.execute(s -> files.findWithFolder(fileId)
                .map(f -> new Target(Path.of(f.getFolder().getPath()).resolve(f.getRelativePath()),
                        Path.of(f.getFolder().getPath()), f.getRelativePath()))
                .orElse(null));
        if (target == null) {
            return;
        }
        try {
            ProbeResult result = probe.probe(target.file());
            List<SidecarSubtitles.Sidecar> sidecars = SidecarSubtitles.find(target.file(), target.root());
            tx.executeWithoutResult(s -> files.findById(fileId).ifPresent(file -> {
                file.applyProbe(result, ProbeService.PROBE_VERSION);
                streams.deleteByFileId(fileId);
                for (ProbeResult.Track track : result.tracks()) {
                    streams.save(MediaStream.embedded(fileId, track));
                }
                for (SidecarSubtitles.Sidecar sidecar : sidecars) {
                    streams.save(MediaStream.sidecar(fileId, sidecar));
                }
            }));
        } catch (IOException | RuntimeException e) {
            ctx.issue(target.relativePath(), ScanIssue.Severity.ERROR, "Could not analyse file: " + e.getMessage());
            tx.executeWithoutResult(s -> files.findById(fileId).ifPresent(f -> f.probeFailed(ProbeService.PROBE_VERSION)));
        }
    }

    private LibraryFolder libraryFolder(long id) {
        return folderRepository.findById(id).orElseThrow();
    }

    static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
