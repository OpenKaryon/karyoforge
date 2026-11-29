package org.openkaryon.karyoforge.biology.variant;
import java.nio.file.Path;
import java.util.UUID;
/** Standalone fresh-process reopen proof; always retain the parent-owned cache after reading. */
public final class VariantSelectionProbe {
    public static void main(String[] args) throws Exception {
        var cache = new VariantCache.Handle(Path.of(args[1]), args[2]);var handle = new VariantSelection.Handle(UUID.fromString(args[2]), UUID.fromString(args[3]), Integer.parseInt(args[4]), Integer.parseInt(args[5]), args[6]);
        try (var store = VariantStore.reopen(Path.of(args[0]), cache, () -> {})) {
            try (var selection = VariantSelection.reopen(store, handle, () -> {})) {System.out.println(java.util.Arrays.toString(selection.page(0, 6, () -> {})));selection.detach();}
            store.detach();
        }
    }
}
