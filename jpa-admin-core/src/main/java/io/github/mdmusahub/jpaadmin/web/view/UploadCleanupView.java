package io.github.mdmusahub.jpaadmin.web.view;

import java.util.List;
import java.util.Objects;

/**
 * Upload maintenance page. Only storage-relative keys enter the model.
 *
 * <p>Draft, internal, not stable API (ARCH-9 exception). Holds no sensitive values (SEC-1).
 */
public record UploadCleanupView(Stage stage, List<FileEntry> files, long candidateBytes, long referencedCount,
                                long missingCount, long excludedCount, long deletedCount, long skippedCount,
                                long failedCount, String previewHref, String confirmHref, String confirmationToken,
                                List<String> messages) {
    public static final String TEMPLATE = "jpa-admin/upload-cleanup";

    public UploadCleanupView {
        Objects.requireNonNull(stage, "stage");
        files = List.copyOf(files);
        messages = List.copyOf(messages);
        Hrefs.require("previewHref", previewHref);
        Hrefs.require("confirmHref", confirmHref);
        if ((stage == Stage.PREVIEW && !files.isEmpty()) != (confirmationToken != null)
                || (confirmationToken != null && confirmationToken.isBlank())) {
            throw new IllegalArgumentException("Only a nonempty preview has a confirmation token");
        }
    }

    /**
     * State of this session's most recent request.
     *
     * <p>Draft, internal, not stable API (ARCH-9 exception). Holds no sensitive values (SEC-1).
     */
    public enum Stage { READY, SCANNING, PREVIEW, COMPLETED, FAILED }

    /**
     * One file in the dry run.
     *
     * <p>Draft, internal, not stable API (ARCH-9 exception). Holds no sensitive values (SEC-1).
     */
    public record FileEntry(String storage, String key, long bytes) {
        public FileEntry {
            Objects.requireNonNull(storage, "storage");
            Objects.requireNonNull(key, "key");
        }
    }

    @Override
    public String toString() {
        return "UploadCleanupView[" + stage + ", files=" + files.size() + "]";
    }
}
