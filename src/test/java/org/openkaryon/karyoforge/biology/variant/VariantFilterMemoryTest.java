package org.openkaryon.karyoforge.biology.variant;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import static org.junit.Assert.*;
/** Also runs in the production-class proof JVM with a 32 MiB heap. */
public final class VariantFilterMemoryTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void largeSourceUsesStreamingNumericPredicatesAndNarrowsHighCardinalityFallbackFirst() throws Exception {
        var source = temp.newFile("large source.vcf").toPath();
        try (var output = Files.newBufferedWriter(source)) {output.write(VariantFilterTest.HEADER);for (int row = 0; row < 300000; row++) output.write("chr1\t" + (row + 1) + "\tid-" + row + "\tA\tC\t.\tPASS\tN=" + (row % 13) + ";T=" + (row % 2 == 0 ? "even" : "odd") + "\n");}
        assertTrue(Files.size(source) > 12 * 1024 * 1024);
        var limits = new VariantStore.Limits(256L * 1024 * 1024, 65536, 100000, 1024 * 1024, 2);
        try (var store = VariantStore.open(source, temp.newFolder().toPath(), limits, (fraction, rows) -> {}, () -> {})) {
            assertFalse(store.indexed(store.schema().indexOf("ID")));
            try (var result = VariantFilter.select("ID ~ '^id-29999[0-9]$' and POS > 299995 and (T = even or T = odd)", store, 1024 * 1024, () -> {})) {
                assertEquals(5, result.handle().matches());assertArrayEquals(new int[]{299995,299996,299997,299998,299999}, result.page(0, 200, () -> {}));
            }
        }
    }
}
