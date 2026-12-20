package io.github.mdmusahub.jpaadmin.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mdmusahub.jpaadmin.metadata.AdminEntityRegistry;
import io.github.mdmusahub.jpaadmin.testsupport.UploadTestPersistence;
import io.github.mdmusahub.jpaadmin.testsupport.uploadmodel.Dossier;
import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView;
import io.github.mdmusahub.jpaadmin.web.view.UploadCleanupView.Stage;
import jakarta.persistence.EntityManager;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class UploadCleanupServiceTest {
    @TempDir Path directory;
    private final UUID owner = UUID.randomUUID();
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final TestClock clock = new TestClock();
    private final AdminEntityRegistry registry = UploadTestPersistence.registry();
    private EntityManager reader;
    private UploadTargets targets;
    private LocalStorageProvider local;
    private UploadCleanupService cleanup;
    private Path root;

    private static final class TestClock extends Clock {
        private Instant now = Instant.parse("2090-01-01T12:00:00Z");
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }

    @BeforeEach
    void prepare() throws IOException {
        root = Files.createDirectory(directory.resolve("storage"));
        var settings = Map.of("default", new StorageSettings("default", "local", root.toString(), 1024, "/media"));
        local = new LocalStorageProvider(settings, "/console/files", List.of(), new SecureRandom(), clock);
        targets = UploadTargets.of(registry, settings);
        reader = UploadTestPersistence.entityManager();
        reader.getTransaction().begin();
        reader.createQuery("delete from Dossier").executeUpdate();
        reader.getTransaction().commit();
        cleanup = service(new UploadCleanupQueries(reader, registry));
    }

    private UploadCleanupService service(UploadCleanupQueries queries) {
        return new UploadCleanupService(local, targets, queries, clock, "/console", worker);
    }

    @AfterEach
    void close() {
        cleanup.close();
        reader.close();
    }

    private StoredFile upload() throws IOException {
        return local.store("default", "scans", "png", new ByteArrayInputStream(new byte[]{1, 2, 3}), 1024);
    }

    private void reference(StoredFile file, boolean hidden) {
        try (EntityManager writer = UploadTestPersistence.entityManager()) {
            writer.getTransaction().begin();
            Dossier row = new Dossier();
            if (hidden) {
                row.setPrivateAttachment(local.url(file));
            } else {
                row.setScan(local.url(file));
            }
            writer.persist(row);
            writer.getTransaction().commit();
        }
    }

    private UploadCleanupView finished() throws Exception {
        worker.submit(() -> {}).get(30, TimeUnit.SECONDS);
        return cleanup.current(owner);
    }

    private UploadCleanupView preview() throws Exception {
        assertThat(cleanup.preview(owner)).isTrue();
        return finished();
    }

    private UploadCleanupView confirm(UploadCleanupView review) throws Exception {
        assertThat(cleanup.confirm(owner, review.confirmationToken(), true)).isTrue();
        return finished();
    }

    @Test
    void onlyReviewedOldFilesCanBeDeletedAndNewReferencesWin() throws Exception {
        StoredFile candidate = upload();
        StoredFile held = upload();
        StoredFile hidden = upload();
        StoredFile claimedLater = upload();
        StoredFile recent = upload();
        Files.setLastModifiedTime(root.resolve(recent.key()), FileTime.from(clock.instant().minusSeconds(86399)));
        reference(held, false);
        reference(held, false);
        reference(hidden, true);
        Path foreign = Files.writeString(root.resolve("manual.txt"), "keep");
        UploadCleanupView review = preview();
        assertThat(review.stage()).isEqualTo(Stage.PREVIEW);
        assertThat(review.files()).extracting(UploadCleanupView.FileEntry::key)
                .containsExactlyInAnyOrder(candidate.key(), claimedLater.key());
        assertThat(review.candidateBytes()).isEqualTo(6);
        assertThat(review.referencedCount()).isEqualTo(2);
        assertThat(review.excludedCount()).isEqualTo(2);
        assertThat(Files.readAllBytes(root.resolve(candidate.key()))).containsExactly(1, 2, 3);
        reference(claimedLater, true);
        StoredFile newArrival = upload();
        UploadCleanupView result = confirm(review);
        assertThat(result.deletedCount()).isOne();
        assertThat(result.skippedCount()).isOne();
        assertThat(root.resolve(candidate.key())).doesNotExist();
        for (StoredFile file : List.of(held, hidden, claimedLater, recent, newArrival)) {
            assertThat(root.resolve(file.key())).exists();
        }
        assertThat(foreign).exists();
    }

    @Test
    void referenceCheckDoesNotDependOnConsoleVisibility() throws Exception {
        StoredFile held = upload();
        reference(held, false);
        cleanup = service(new UploadCleanupQueries(reader, AdminEntityRegistry.empty()));
        UploadCleanupView review = preview();
        assertThat(review.files()).isEmpty();
        assertThat(review.confirmationToken()).isNull();
        assertThat(cleanup.confirm(owner, null, true)).isFalse();
        assertThat(root.resolve(held.key())).exists();
    }

    @Test
    void consentIsSessionBoundSingleUseAndExpiresAtTenMinutes() throws Exception {
        StoredFile file = upload();
        assertThat(cleanup.confirm(owner, "unknown", true)).isFalse();
        String first = preview().confirmationToken();
        assertThat(cleanup.confirm(owner, first, false)).isFalse();
        assertThat(cleanup.confirm(UUID.randomUUID(), first, true)).isFalse();
        assertThat(cleanup.confirm(owner, first + "x", true)).isFalse();
        String second = preview().confirmationToken();
        assertThat(cleanup.confirm(owner, first, true)).isFalse();
        clock.now = clock.now.plusSeconds(600);
        assertThat(cleanup.confirm(owner, second, true)).isFalse();
        assertThat(root.resolve(file.key())).exists();
        String current = preview().confirmationToken();
        assertThat(cleanup.confirm(owner, current, true)).isTrue();
        assertThat(cleanup.confirm(owner, current, true)).isFalse();
        assertThat(finished().deletedCount()).isOne();
        assertThat(cleanup.confirm(owner, current, true)).isFalse();
    }

    @Test
    void aSaveReservationLastsThroughTransactionCompletion() throws Exception {
        StoredFile file = upload();
        var review = preview();
        TransactionSynchronizationManager.initSynchronization();
        try {
            assertThat(local.use.reserve(file)).isTrue();
            assertThat(confirm(review).skippedCount()).isOne();
            assertThat(root.resolve(file.key())).exists();
        } finally {
            var callbacks = TransactionSynchronizationManager.getSynchronizations();
            TransactionSynchronizationManager.clearSynchronization();
            callbacks.forEach(callback -> callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        }
        assertThat(confirm(preview()).deletedCount()).isOne();
    }

    @Test
    void filesBecomeEligibleAtExactlyTwentyFourHours() throws Exception {
        StoredFile file = upload();
        Files.setLastModifiedTime(root.resolve(file.key()), FileTime.from(clock.instant().minusSeconds(86399)));
        assertThat(preview().files()).isEmpty();
        clock.now = clock.now.plusSeconds(1);
        assertThat(preview().files()).hasSize(1);
        assertThat(root.resolve(file.key())).exists();
    }

    @Test
    void unreadableReferenceScanOffersNoConfirmation() throws Exception {
        StoredFile file = upload();
        cleanup = service(new UploadCleanupQueries(reader, registry) {
            @Override public boolean held(StoredFile candidate) {
                throw new IllegalStateException("private diagnostic");
            }
        });
        var view = preview();
        assertThat(view.stage()).isEqualTo(Stage.FAILED);
        assertThat(view.confirmationToken()).isNull();
        assertThat(view.messages().toString()).doesNotContain("private diagnostic", "Exception");
        assertThat(root.resolve(file.key())).exists();
    }

    @Test
    void aChangedFileAMissingFileAndAnInFlightSaveAreSkipped() throws Exception {
        StoredFile changed = upload();
        StoredFile missing = upload();
        StoredFile saving = upload();
        UploadCleanupView review = preview();
        Files.writeString(root.resolve(changed.key()), "changed");
        local.delete(missing);
        assertThat(local.use.beginRemoval(saving)).isTrue();
        try {
            assertThat(local.use.reserve(saving)).isFalse();
            assertThat(confirm(review).skippedCount()).isEqualTo(3);
        } finally {
            local.use.endRemoval(saving);
        }
        assertThat(root.resolve(changed.key())).hasContent("changed");
        assertThat(root.resolve(saving.key())).exists();
    }

    @Test
    void failedReferenceRecheckStopsWithoutExposingDetails() throws Exception {
        StoredFile file = upload();
        cleanup = service(new UploadCleanupQueries(reader, registry) {
            private int checks;
            @Override public boolean held(StoredFile candidate) {
                if (++checks > 1) {
                    throw new IllegalStateException("private diagnostic " + directory);
                }
                return false;
            }
        });
        var result = confirm(preview());
        assertThat(result.stage()).isEqualTo(Stage.FAILED);
        assertThat(result.failedCount()).isOne();
        assertThat(result.messages().toString()).doesNotContain("Exception", "private diagnostic", directory.toString());
        assertThat(root.resolve(file.key())).exists();
    }

    @Test
    void replacedParentCannotRedirectDeletionOutsideTheRoot() throws Exception {
        StoredFile file = upload();
        var review = preview();
        Path folder = root.resolve("scans");
        Path outside = directory.resolve("outside");
        Files.move(folder, outside);
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        if (windows) {
            Process junction = new ProcessBuilder("cmd", "/c", "mklink", "/J", folder.toString(), outside.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            assertThat(junction.waitFor()).isZero();
        } else {
            Files.createSymbolicLink(folder, outside);
        }
        try {
            assertThat(confirm(review).deletedCount()).isZero();
            assertThat(outside.resolve(folder.relativize(root.resolve(file.key())))).exists();
            assertThatThrownBy(() -> LocalCleanup.checkedRoot(folder.toString())).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> new StoredFile("default", "../" + file.key())).isInstanceOf(IllegalArgumentException.class);
        } finally {
            Files.delete(folder);
        }
    }
}
