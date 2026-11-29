package org.openkaryon.karyoforge.biology.study;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Writes only a new explicitly named folder. Partial work is retained on failure or cancellation. */
public final class StudyScaffold {
    private StudyScaffold() {}

    public static Path create(Path parent, String name, StudyTemplate template, BooleanSupplier cancelled) throws IOException {
        if (!validName(name)) throw new IllegalArgumentException("Choose a simple new folder name.");
        Objects.requireNonNull(template, "Study template");
        Objects.requireNonNull(cancelled, "Cancellation check");
        Path directory = parent.toRealPath();
        Identity parentIdentity = Identity.read(directory);
        Path target = directory.resolve(name);
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("A file or folder with that name already exists.");
        checkCancelled(cancelled, null);
        var files = template.files();
        for (String relative : files.keySet()) {
            Path file = target.resolve(relative).normalize();
            if (!file.startsWith(target) || file.equals(target)) throw new IOException("Invalid template path.");
        }
        parentIdentity.verify();
        Files.createDirectory(target);
        var owned = new LinkedHashMap<Path, Identity>();
        String token = UUID.randomUUID().toString();
        boolean complete = false;
        try {
            owned.put(target, Identity.claim(target, token));
            for (var entry : files.entrySet()) {
                checkCancelled(cancelled, target);
                parentIdentity.verify();
                for (Identity identity : owned.values()) identity.verify();
                Path file = target.resolve(entry.getKey());
                Path current = target;
                for (Path part : target.relativize(file.getParent())) {
                    current = current.resolve(part);
                    if (!owned.containsKey(current)) {
                        // An unexpected existing folder is not adopted into this creation operation.
                        Files.createDirectory(current);
                        owned.put(current, Identity.claim(current, token));
                    }
                    owned.get(current).verify();
                }
                parentIdentity.verify();
                for (Identity identity : owned.values()) identity.verify();
                Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                for (Identity identity : owned.values()) identity.verify();
            }
            checkCancelled(cancelled, target);
            parentIdentity.verify();
            for (Identity identity : owned.values()) identity.verify();
            removeMarkers(owned);
            complete = true;
            return target;
        } catch (IOException failure) {
            throw new IOException("Study creation stopped. Files already created remain in " + target + ". " + failure.getMessage(), failure);
        } finally {
            if (!complete) {
                // Remove only this operation's temporary markers while their directories still match.
                // Replaced or redirected directories are retained without further mutation.
                try { removeMarkers(owned); } catch (IOException retained) { }
            }
        }
    }

    public static boolean validName(String name) {
        if (name == null || name.isBlank() || name.length() > 255 || !name.equals(name.strip())
                || name.equals(".") || name.equals("..") || name.endsWith(".")) return false;
        for (int index = 0; index < name.length(); index++) {
            char ch = name.charAt(index);
            if (ch < 32 || ch == 127 || "\\/:*?\"<>|".indexOf(ch) >= 0) return false;
            if (Character.isHighSurrogate(ch)) {
                if (++index >= name.length() || !Character.isLowSurrogate(name.charAt(index))) return false;
            } else if (Character.isLowSurrogate(ch)) return false;
        }
        String stem = name.split("\\.", 2)[0].stripTrailing().toUpperCase(Locale.ROOT);
        return !stem.matches("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]");
    }

    private static void checkCancelled(BooleanSupplier cancelled, Path created) {
        if (cancelled.getAsBoolean()) throw new Cancelled(created);
    }

    public static final class Cancelled extends CancellationException {
        private final Path created;
        private Cancelled(Path created) {
            super(created == null ? "Study creation cancelled before creating a folder."
                    : "Study creation cancelled. Files already created remain in " + created + ".");
            this.created = created;
        }
        public Path createdDirectory() { return created; }
    }

    private static void removeMarkers(LinkedHashMap<Path, Identity> owned) throws IOException {
        for (Identity identity : owned.values()) identity.verify();
        var reverse = new java.util.ArrayList<>(owned.values());
        java.util.Collections.reverse(reverse);
        for (Identity identity : reverse) {
            identity.verify();
            Files.delete(identity.marker);
        }
    }

    private record Identity(Path path, Object key, Path marker, String token) {
        static Identity read(Path path) throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.isSymbolicLink() || !path.toRealPath().equals(path))
                throw new IOException("A study folder is not an ordinary local directory.");
            return new Identity(path, attributes.fileKey(), null, null);
        }
        static Identity claim(Path path, String token) throws IOException {
            Identity directory = read(path);
            Path marker = path.resolve(".karyoforge-create-" + token);
            Files.writeString(marker, token, StandardCharsets.US_ASCII,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            var owned = new Identity(path, directory.key, marker, token);
            owned.verify();
            return owned;
        }
        void verify() throws IOException {
            Identity current = read(path);
            if (key != null && !key.equals(current.key)) throw new IOException("A selected or newly created study folder was replaced.");
            if (marker != null) {
                var attributes = Files.readAttributes(marker, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attributes.isRegularFile() || attributes.isSymbolicLink() || attributes.size() != token.length())
                    throw new IOException("Study directory ownership changed.");
                try (var channel = Files.newByteChannel(marker, java.util.Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                    var bytes = java.nio.ByteBuffer.allocate(token.length() + 1);
                    while (bytes.hasRemaining() && channel.read(bytes) != -1) { }
                    if (bytes.position() != token.length() || !new String(bytes.array(), 0, bytes.position(), StandardCharsets.US_ASCII).equals(token))
                        throw new IOException("Study directory ownership changed.");
                }
            }
        }
    }
}
