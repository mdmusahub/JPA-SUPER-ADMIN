package io.github.mdmusahub.jpaadmin.storage;

import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView;
import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView.FileEntry;
import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView.Stage;
import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Internal, local-only maintenance. Session owners and reviewed snapshots never come from request parameters. */
public final class UploadCleanupService implements AutoCloseable {
    private static final Duration PROTECTION = Duration.ofHours(24);
    private static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final int MAX_JOBS = 32;
    private static final String UNAVAILABLE = "Cleanup needs local storage and a complete upload reference scan.";
    private static final String EXPIRED = "This preview expired. Scan again before deleting files.";

    private record Candidate(StoredFile file, LocalCleanup.Stamp stamp) {}
    private record Review(UploadCleanupView view, List<Candidate> candidates, Instant expires) {}

    private final LocalStorageProvider local;
    private final UploadTargets targets;
    private final UploadCleanupQueries queries;
    private final Clock clock;
    private final String previewHref;
    private final String confirmHref;
    private final SecureRandom random = new SecureRandom();
    private final Map<UUID, Review> reviews = new HashMap<>();
    private final ScheduledThreadPoolExecutor worker;
    private boolean sweeping;

    public UploadCleanupService(StorageProvider provider, UploadTargets targets, UploadCleanupQueries queries,
                                Clock clock, String basePath) {
        this(provider, targets, queries, clock, basePath, new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "jpa-admin-upload-cleanup");
            thread.setDaemon(true);
            return thread;
        }));
    }

    UploadCleanupService(StorageProvider provider, UploadTargets targets, UploadCleanupQueries queries,
                         Clock clock, String basePath, ScheduledThreadPoolExecutor worker) {
        this.worker = worker;
        this.local = provider instanceof LocalStorageProvider storage ? storage : null;
        this.targets = targets;
        this.queries = queries;
        this.clock = clock;
        this.previewHref = basePath + "/uploads/cleanup/preview";
        this.confirmHref = basePath + "/uploads/cleanup/confirm";
    }

    /** A refresh only reads status. Never launch work from a GET. */
    public synchronized UploadCleanupView current(UUID owner) {
        if (local == null || targets.isEmpty()) {
            return state(Stage.FAILED, UNAVAILABLE);
        }
        Review review = reviews.get(owner);
        if (review == null) {
            return state(Stage.READY, "Scan for unused uploads. A scan changes nothing.");
        }
        if (expired(review)) {
            reviews.remove(owner);
            return state(Stage.FAILED, EXPIRED);
        }
        return review.view();
    }

    /** Schedule one scan for this session. A new scan invalidates the old preview. */
    public synchronized boolean preview(UUID owner) {
        return submit(owner, null);
    }

    /** Verify and consume a preview atomically, before putting any removal on the worker queue. */
    public synchronized boolean confirm(UUID owner, String token, boolean acknowledged) {
        Review review = reviews.get(owner);
        if (!acknowledged || token == null || review == null || expired(review)
                || review.view().stage() != Stage.PREVIEW || !token.equals(review.view().confirmationToken())) {
            return false;
        }
        return submit(owner, review);
    }

    private boolean expired(Review review) {
        return review.expires() != null && !clock.instant().isBefore(review.expires());
    }

    private boolean submit(UUID owner, Review approved) {
        Review previous = reviews.get(owner);
        if (local == null || targets.isEmpty() || (previous == null && reviews.size() >= MAX_JOBS)
                || (previous != null && previous.view().stage() == Stage.SCANNING)) {
            return false;
        }
        String message = approved == null ? "Scanning uploads…" : "Checking references and removing confirmed files…";
        reviews.put(owner, new Review(state(Stage.SCANNING, message), List.of(), null));
        if (!sweeping) {
            worker.scheduleWithFixedDelay(this::expire, 1, 1, TimeUnit.MINUTES);
            sweeping = true;
        }
        worker.execute(() -> run(owner, approved));
        return true;
    }

    private void run(UUID owner, Review approved) {
        Review result;
        try {
            result = approved == null ? scan() : remove(approved);
        } catch (IOException | RuntimeException failure) {
            result = result(state(Stage.FAILED, "Cleanup stopped. Check storage access and database availability, then scan again."));
        }
        finish(owner, result);
    }

    private synchronized void finish(UUID owner, Review result) {
        reviews.put(owner, result);
    }

    private synchronized void expire() {
        reviews.values().removeIf(this::expired);
    }

    private Review scan() throws IOException {
        // Validate every root before allowing the report to walk even the first one.
        Map<String, Path> roots = new HashMap<>();
        for (UploadTargets.Target target : targets.all()) {
            if (!roots.containsKey(target.storage())) {
                Path root = local.cleanupRoot(target.storage());
                for (Path existing : roots.values()) {
                    if (root.startsWith(existing) || existing.startsWith(root)) {
                        return result(state(Stage.FAILED, "Storage folders overlap. Separate them before cleanup."));
                    }
                }
                roots.put(target.storage(), root);
            }
        }
        OrphanUploadReport.Report report = queries.report(local, targets);
        if (!report.storagesNotScanned().isEmpty()) {
            return result(state(Stage.FAILED, UNAVAILABLE));
        }
        var candidates = new ArrayList<Candidate>();
        var files = new ArrayList<FileEntry>();
        long referenced = report.filesHeld();
        long excluded = report.notConsoleFiles();
        long bytes = 0;
        Instant cutoff = clock.instant().minus(PROTECTION);
        for (OrphanUploadReport.Orphan orphan : report.orphans()) {
            StoredFile file = new StoredFile(orphan.storage(), orphan.key());
            if (queries.held(file)) {
                referenced++;
                continue;
            }
            LocalCleanup.Stamp stamp = local.inspectForCleanup(file);
            if (!stamp.oldEnough(cutoff)) {
                excluded++;
                continue;
            }
            candidates.add(new Candidate(file, stamp));
            files.add(new FileEntry(file.storage(), file.key(), stamp.bytes()));
            bytes += stamp.bytes();
        }
        String token = files.isEmpty() ? null : token();
        UploadCleanupView view = new UploadCleanupView(Stage.PREVIEW, files, bytes, referenced, report.missingFiles(),
                excluded, 0, 0, 0, previewHref, confirmHref, token, List.of("Dry run complete. No files were deleted."));
        return new Review(view, List.copyOf(candidates), clock.instant().plus(LIFETIME));
    }

    private Review remove(Review approved) {
        if (expired(approved)) {
            return result(state(Stage.FAILED, EXPIRED));
        }
        long deleted = 0;
        long failed = 0;
        boolean stopped = false;
        for (Candidate candidate : approved.candidates()) {
            if (Thread.currentThread().isInterrupted()) {
                stopped = true;
                break;
            }
            StoredFile file = candidate.file();
            if (!candidate.stamp().oldEnough(clock.instant().minus(PROTECTION)) || !local.use.beginRemoval(file)) {
                continue;
            }
            try {
                if (!queries.held(file) && local.removeIfUnchanged(file, candidate.stamp())) {
                    deleted++;
                }
            } catch (IOException failure) {
                failed++;
            } catch (RuntimeException unavailable) {
                failed++;
                stopped = true;
                break;
            } finally {
                local.use.endRemoval(file);
            }
        }
        long skipped = approved.candidates().size() - deleted - failed;
        String message = stopped ? "Cleanup stopped because a safety check failed. Check the database and storage."
                : failed > 0 ? "Some files could not be removed. Check storage access and scan again."
                : "Cleanup complete.";
        return result(new UploadCleanupView(stopped ? Stage.FAILED : Stage.COMPLETED, List.of(), 0, 0, 0, 0,
                deleted, skipped, failed, previewHref, confirmHref, null, List.of(message)));
    }

    private Review result(UploadCleanupView view) {
        return new Review(view, List.of(), clock.instant().plus(LIFETIME));
    }

    private UploadCleanupView state(Stage stage, String message) {
        return new UploadCleanupView(stage, List.of(), 0, 0, 0, 0, 0, 0, 0, previewHref, confirmHref, null, List.of(message));
    }

    private String token() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    @Override
    public void close() {
        worker.shutdownNow();
    }
}
