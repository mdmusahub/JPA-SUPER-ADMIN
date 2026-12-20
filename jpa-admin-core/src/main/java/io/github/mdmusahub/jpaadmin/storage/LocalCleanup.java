package io.github.mdmusahub.jpaadmin.storage;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;

/** The local provider's stricter maintenance operations. Never create a root or follow a linked root. */
final class LocalCleanup {
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;

    record Stamp(Object identity, FileTime created, FileTime modified, long bytes) {
        boolean oldEnough(Instant cutoff) {
            return !created.toInstant().isAfter(cutoff) && !modified.toInstant().isAfter(cutoff);
        }
    }

    private LocalCleanup() {}

    static Path checkedRoot(String location) throws IOException {
        Path root = Path.of(location).toAbsolutePath().normalize();
        if (root.getParent() == null) {
            throw new IOException("Invalid storage root");
        }
        Path current = root.getRoot();
        for (Path part : root) {
            current = current.resolve(part);
            requireDirectory(current);
        }
        return root;
    }

    private static void requireDirectory(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, NO_LINKS);
        if (!attributes.isDirectory() || attributes.isOther() || attributes.isSymbolicLink()
                || !path.toRealPath().equals(path)) {
            throw new IOException("Unsafe storage directory");
        }
    }

    private static Stamp stamp(BasicFileAttributes attributes) throws IOException {
        if (!attributes.isRegularFile() || attributes.isOther() || attributes.isSymbolicLink()) {
            throw new IOException("Unsafe file");
        }
        return new Stamp(attributes.fileKey(), attributes.creationTime(), attributes.lastModifiedTime(), attributes.size());
    }

    static Stamp inspect(Path root, StoredFile file) throws IOException {
        Path path = root;
        List<String> parts = StoragePaths.keyParts(file.key()).orElseThrow();
        for (int i = 0; i < parts.size() - 1; i++) {
            path = path.resolve(parts.get(i));
            requireDirectory(path);
        }
        path = path.resolve(parts.get(parts.size() - 1));
        Stamp result = stamp(Files.readAttributes(path, BasicFileAttributes.class, NO_LINKS));
        if (!path.toRealPath().startsWith(root)) {
            throw new IOException("Unsafe file");
        }
        return result;
    }

    static boolean remove(Path root, StoredFile file, Stamp expected) throws IOException {
        try {
            if (!expected.equals(inspect(root, file))) {
                return false;
            }
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(root.getRoot())) {
                if (stream instanceof SecureDirectoryStream<Path> secure) {
                    Path path = root.getRoot().relativize(root.resolve(file.key()));
                    return removeRelative(secure, path, expected);
                }
            }
            // Windows has no SecureDirectoryStream. Revalidate the full chain and the file at the point of use.
            checkedRoot(root.toString());
            return expected.equals(inspect(root, file)) && Files.deleteIfExists(root.resolve(file.key()));
        } catch (NoSuchFileException gone) {
            return false;
        }
    }

    private static boolean removeRelative(SecureDirectoryStream<Path> directory, Path path, Stamp expected)
            throws IOException {
        Path first = path.getName(0);
        if (path.getNameCount() > 1) {
            try (SecureDirectoryStream<Path> child = directory.newDirectoryStream(first, NO_LINKS)) {
                return removeRelative(child, path.subpath(1, path.getNameCount()), expected);
            }
        }
        BasicFileAttributes attributes = directory.getFileAttributeView(first, BasicFileAttributeView.class, NO_LINKS)
                .readAttributes();
        if (!expected.equals(stamp(attributes))) {
            return false;
        }
        directory.deleteFile(first);
        return true;
    }
}
