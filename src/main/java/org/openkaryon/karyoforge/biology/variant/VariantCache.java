package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Flat, explicitly owned cache directories; a live creator and an operation lock protect active work. */
public final class VariantCache {
    private static final String OWNER = "org.openkaryon.karyoforge.variant-cache.v1";
    private static final String MARKER = ".owner", LOCK = ".lock";
    private VariantCache() {}
    public record Handle(Path directory, String token) {
        public Handle { directory = directory.toAbsolutePath().normalize();UUID.fromString(token); }
    }
    public static Handle create(Path root) throws IOException {
        Files.createDirectories(root);Path canonical = root.toRealPath();
        var handle = new Handle(Files.createDirectory(canonical.resolve("variants-" + UUID.randomUUID())), UUID.randomUUID().toString());
        var process = ProcessHandle.current();String started = process.info().startInstant().orElseThrow(() -> new IOException("Cannot identify the cache creator.")).toString();
        try {
            Files.writeString(handle.directory().resolve(MARKER), OWNER + "\n" + handle.token() + "\n" + process.pid() + "\n" + started + "\n", StandardOpenOption.CREATE_NEW);
            Files.createFile(handle.directory().resolve(LOCK));return handle;
        } catch (IOException failure) {
            Files.deleteIfExists(handle.directory().resolve(MARKER));Files.deleteIfExists(handle.directory());throw failure;
        }
    }
    private static List<String> marker(Handle handle) throws IOException {
        Path directory = handle.directory();
        if (!directory.getFileName().toString().matches("variants-[a-f0-9-]{36}") || !directory.toRealPath().equals(directory)) throw new IOException("Invalid owned variant cache directory.");
        UUID.fromString(directory.getFileName().toString().substring(9));
        Path marker = directory.resolve(MARKER);regular(marker);
        if (Files.size(marker) > 1024) throw new IOException("Variant cache ownership marker is oversized.");
        var lines = Files.readAllLines(marker);
        if (lines.size() != 4 || !lines.get(0).equals(OWNER) || !lines.get(1).equals(handle.token())) throw new IOException("Variant cache ownership does not match this session.");
        try {Long.parseLong(lines.get(2));Instant.parse(lines.get(3));} catch (RuntimeException invalid) {throw new IOException("Invalid variant cache creator identity.", invalid);}return lines;
    }
    static BasicFileAttributes regular(Path path) throws IOException {
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || !path.toRealPath().equals(path.toAbsolutePath().normalize())) throw new IOException("Variant cache/source requires a regular local file without redirected cache paths.");return attributes;
    }
    public static Lease acquire(Handle handle) throws IOException {
        marker(handle);Path path = handle.directory().resolve(LOCK);regular(path);
        var channel = FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock lock;
            try {lock = channel.tryLock();} catch (java.nio.channels.OverlappingFileLockException busy) {throw new IOException("Variant cache is in use by another operation.", busy);}
            if (lock == null) throw new IOException("Variant cache is in use by another operation.");
            try {marker(handle);return new Lease(handle, channel, lock);} catch (IOException failure) {lock.release();throw failure;}
        } catch (IOException | RuntimeException failure) {channel.close();throw failure;}
    }
    public static final class Lease implements AutoCloseable {
        private final Handle handle;
        private final FileChannel channel;
        private final FileLock lock;
        private boolean closed;
        private Lease(Handle handle, FileChannel channel, FileLock lock) {this.handle = handle;this.channel = channel;this.lock = lock;}
        public Handle handle() { return handle; }
        Path path(String name) throws IOException {
            if (closed || !allowed(name) || name.equals(MARKER) || name.equals(LOCK)) throw new IOException("Invalid owned variant cache file.");
            marker(handle);return handle.directory().resolve(name);
        }
        void unchangedOwner() throws IOException {if (closed) throw new IOException("Variant cache is closed.");marker(handle);}
        public void delete() throws IOException {
            unchangedOwner();var directoryIdentity = Files.readAttributes(handle.directory(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);var children = new ArrayList<Path>();
            for (int attempt = 0; ; attempt++) {
                unchangedOwner();children.clear();Path unexpected = null;
                try (DirectoryStream<Path> files = Files.newDirectoryStream(handle.directory())) {
                    for (Path file : files) {
                        if (children.size() == 16_384 || !allowed(file.getFileName().toString())) {unexpected = file;break;}
                        regular(file);children.add(file);
                    }
                }
                if (unexpected == null) break;
                if (attempt == 40) throw new IOException("Unexpected files in the owned variant cache; retaining it: " + unexpected.getFileName());
                pauseCleanup();
            }
            // Validate all direct children before deleting any; this cache never creates subdirectories.
            for (Path file : children) if (!file.getFileName().toString().equals(LOCK)) Files.delete(file);
            close();Files.delete(handle.directory().resolve(LOCK));deleteEmptyDirectory(handle.directory(), directoryIdentity);
        }
        @Override public void close() throws IOException {
            if (closed) return;closed = true;try {lock.release();} finally {channel.close();}
        }
    }
    private static void pauseCleanup() throws IOException {
        try {Thread.sleep(25);}catch (InterruptedException interrupted) {Thread.currentThread().interrupt();throw new IOException("Variant cache cleanup was interrupted.", interrupted);}
    }
    // Windows can briefly retain pending directory entries after all owned files were deleted.
    // Retry only removal of the same empty directory; never remove additional children here.
    private static void deleteEmptyDirectory(Path directory, BasicFileAttributes identity) throws IOException {
        for (int attempt = 0; ; attempt++) {
            var current = Files.readAttributes(directory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!current.isDirectory() || !directory.toRealPath().equals(directory) || !java.util.Objects.equals(current.fileKey(), identity.fileKey()) || !current.creationTime().equals(identity.creationTime())) throw new IOException("Variant cache directory identity changed during cleanup.");
            try {Files.delete(directory);return;}
            catch (java.nio.file.DirectoryNotEmptyException pending) {
                if (attempt == 40) throw pending;
                pauseCleanup();
            }
        }
    }
    private static boolean allowed(String name) {return name.matches("export-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.data") || List.of(MARKER, LOCK, "source.vcf", "spool", "offsets", "schema", "schema.pending").contains(name) || name.matches("[0-9]{1,4}\\.(num|txt|dict)") || name.matches("filter-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.(tmp|bits|meta)") || name.matches("order-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.(rows|meta)") || name.matches("sort-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}\\.tmp");}
    /** Only old marked sessions with a dead creator and an available operation lock are reclaimed. */
    public static int sweep(Path root, Duration age, Runnable cancellation) throws IOException {
        if (age.compareTo(Duration.ofDays(1)) < 0) throw new IllegalArgumentException("Variant cache retention must be at least one day.");
        if (!Files.isDirectory(root)) return 0;Path canonical = root.toRealPath();int checked = 0, removed = 0;
        try (DirectoryStream<Path> children = Files.newDirectoryStream(canonical, "variants-*")) {
            for (Path directory : children) {
                cancellation.run();if (++checked > 16_384) break;
                try {
                    if (!directory.toRealPath().equals(directory) || !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) continue;
                    Path path = directory.resolve(MARKER);regular(path);if (Files.size(path) > 1024 || Files.getLastModifiedTime(path).toInstant().isAfter(Instant.now().minus(age))) continue;
                    var lines = Files.readAllLines(path);if (lines.size() != 4 || !lines.getFirst().equals(OWNER)) continue;
                    var handle = new Handle(directory, lines.get(1));var creator = ProcessHandle.of(Long.parseLong(lines.get(2)));
                    if (creator.isPresent() && creator.get().isAlive() && creator.get().info().startInstant().map(value -> value.toString().equals(lines.get(3))).orElse(true)) continue;
                    try (var lease = acquire(handle)) {cancellation.run();lease.delete();removed++;}
                } catch (IOException | IllegalArgumentException ignored) { /* Unknown, redirected or busy sessions remain untouched. */ }
            }
        }
        return removed;
    }
}
