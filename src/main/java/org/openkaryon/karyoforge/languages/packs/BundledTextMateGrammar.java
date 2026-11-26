package org.openkaryon.karyoforge.languages.packs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BundledTextMateGrammar {
    private BundledTextMateGrammar() {}

    static synchronized Path materialize(Path systemDirectory, String id, List<String> names) throws IOException {
        Map<String, byte[]> resources = new LinkedHashMap<>();
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        for (String name : names) {
            try (var source = BundledTextMateGrammar.class.getResourceAsStream("/languages/" + id + "/" + name)) {
                if (source == null) throw new IOException("Missing TextMate resource " + name);
                byte[] bytes = source.readAllBytes();
                resources.put(name, bytes);
                digest.update(name.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(bytes);
                digest.update((byte) 0);
            }
        }

        Path base = systemDirectory.toRealPath();
        Path root = base.resolve("karyoforge").resolve("textmate")
                .resolve(id + "-" + HexFormat.of().formatHex(digest.digest()));
        for (var entry : resources.entrySet()) {
            Path destination = root.resolve(entry.getKey()).normalize();
            if (!destination.startsWith(root)) throw new IOException("TextMate resource is outside the bundle");
            ensureDirectories(base, destination.getParent());
            writeResource(destination, entry.getValue());
        }
        return root;
    }

    private static void ensureDirectories(Path base, Path directory) throws IOException {
        Path current = base;
        for (Path component : base.relativize(directory)) {
            current = current.resolve(component);
            try {
                Files.createDirectory(current);
            } catch (FileAlreadyExistsException existing) {
                if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)
                        || !current.toRealPath().equals(current)) {
                    throw new IOException("Unsafe TextMate cache directory " + current, existing);
                }
            }
        }
    }

    private static void writeResource(Path destination, byte[] content) throws IOException {
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(destination, LinkOption.NOFOLLOW_LINKS)
                    || !destination.toRealPath().equals(destination)) {
                throw new IOException("Unsafe TextMate cache file " + destination);
            }
            try (var existing = Files.newInputStream(destination, LinkOption.NOFOLLOW_LINKS)) {
                if (Arrays.equals(existing.readNBytes(content.length + 1), content)) return;
            }
        }

        Path temporary = Files.createTempFile(destination.getParent(), ".bundle-", ".tmp");
        try {
            Files.write(temporary, content);
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unavailable) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
