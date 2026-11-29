package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** Whole-result number and row arrays would exceed the independent 32 MiB proof heap. */
public final class VariantOrderMemoryTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void threeMillionMatchesSortAndStreamWithoutWholeResultArrays() throws Exception {
        int count = 3_000_000;var source = temp.newFile("large numeric VCF.vcf").toPath();
        try (var output = Files.newBufferedWriter(source)) {output.write(VariantFilterTest.HEADER);for (int row = 0; row < count; row++) output.write(VariantOrderTest.row(row + 1, Integer.toString(count - row), "."));}
        assertTrue(Files.size(source) > 100L * 1024 * 1024);var limits = new VariantStore.Limits(512L * 1024 * 1024, 8192, 100000, 256 * 1024, 4);
        try (var store = VariantStore.open(source, temp.newFolder().toPath(), limits, (fraction, rows) -> {}, () -> {});var selected = VariantFilter.select("", store, VariantOrderTest.BUDGET, () -> {});var order = VariantOrder.sort(store, selected.handle(), store.schema().indexOf("N"), true, 512L * 1024 * 1024, () -> {})) {
            var seen = new AtomicInteger();order.scan(row -> assertEquals(count - 1 - seen.getAndIncrement(), row), () -> {});assertEquals(count, seen.get());assertArrayEquals(new int[]{count - 1, count - 2, count - 3}, order.page(0, 3, () -> {}));assertArrayEquals(new int[]{2, 1, 0}, order.page(count - 3, 3, () -> {}));assertArrayEquals(new int[]{0, 1, 2}, selected.page(0, 3, () -> {}));assertTrue(VariantOrderTest.files(store).stream().noneMatch(name -> name.startsWith("sort-")));
        }
    }
}
