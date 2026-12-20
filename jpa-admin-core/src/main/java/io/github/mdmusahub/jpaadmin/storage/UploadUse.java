package io.github.mdmusahub.jpaadmin.storage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Coordinate this provider's console saves with cleanup until the surrounding write transaction completes. */
final class UploadUse {
    private final Map<String, Integer> saving = new HashMap<>();
    private final Set<String> removing = new HashSet<>();

    private static String name(StoredFile file) {
        return file.key().substring(file.key().lastIndexOf('/') + 1);
    }

    synchronized boolean reserve(StoredFile file) {
        String key = name(file);
        if (removing.contains(key)) {
            return false;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    release(key);
                }
            });
            saving.merge(key, 1, Integer::sum);
        }
        return true;
    }

    private synchronized void release(String key) {
        saving.computeIfPresent(key, (name, count) -> count == 1 ? null : count - 1);
    }

    synchronized boolean beginRemoval(StoredFile file) {
        String key = name(file);
        return !saving.containsKey(key) && removing.add(key);
    }

    synchronized void endRemoval(StoredFile file) {
        removing.remove(name(file));
    }
}
