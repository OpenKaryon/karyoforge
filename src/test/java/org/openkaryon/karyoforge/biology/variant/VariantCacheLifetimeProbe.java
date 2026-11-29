package org.openkaryon.karyoforge.biology.variant;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** An independently identified creator or worker whose lifetime the parent test owns. */
public final class VariantCacheLifetimeProbe {
    public static void main(String[] args) throws Exception {
        if (args[0].equals("lease")) {
            var handle = new VariantCache.Handle(Path.of(args[1]), args[2]);
            try (var lease = VariantCache.acquire(handle)) {
                publish(handle, Path.of(args[3]));
                Thread.sleep(45_000);
            }
        } else {
            var handle = VariantCache.create(Path.of(args[1]));
            publish(handle, Path.of(args[2]));
            if (args[0].equals("creator")) Thread.sleep(45_000);
            else if (!args[0].equals("create")) throw new IllegalArgumentException("Unknown cache lifetime probe");
        }
    }

    private static void publish(VariantCache.Handle handle, Path receipt) throws Exception {
        Path pending = receipt.resolveSibling(receipt.getFileName() + ".pending");
        Files.writeString(pending, handle.directory() + "\n" + handle.token() + "\n");
        Files.move(pending, receipt, StandardCopyOption.ATOMIC_MOVE);
    }
}
