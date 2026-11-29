package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class VariantDetailsTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    @Test public void hiddenNonNullFieldsAndTranscriptNoteMatchTheCompleteParsedRow() throws Exception {
        var source = temp.newFile("annotated.vcf").toPath();Files.write(source, VariantStoreTest.fixture());
        try (var store = VariantStore.open(source, temp.newFolder().toPath(), VariantStoreTest.LIMITS, (a,b) -> {}, () -> {})) {
            for (int row = 0; row < store.rows(); row++) {
                var complete = store.row(row, () -> {});String[] values = complete.values();var page = VariantDetails.read(store, new VariantDetails.Query(row, 0), () -> {});
                assertEquals(complete.note(), page.note());assertFalse(page.noteClipped());assertEquals(values.length, page.nextColumn());
                var expected = new ArrayList<VariantDetails.Field>();for (int column = 0; column < values.length; column++) if (values[column] != null) expected.add(new VariantDetails.Field(column, values[column], false));assertEquals(expected, page.fields());
                assertTrue(page.fields().stream().anyMatch(field -> field.column() == store.schema().indexOf("ID")));assertTrue(page.fields().stream().anyMatch(field -> field.column() == store.schema().indexOf("NOTE")) || values[store.schema().indexOf("NOTE")] == null);
            }
        }
    }
    @Test public void fieldPagesTraverseEverySchemaColumnIncludingAnAllMissingRange() throws Exception {
        var source = temp.newFile("wide.vcf").toPath();var text = new StringBuilder("##fileformat=VCFv4.3\n");for (int column = 0; column < 300; column++) text.append("##INFO=<ID=X").append(column).append(",Number=1,Type=String>\n");text.append("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t1\t.\tA\tG\t.\t.\tX299=last\n");Files.writeString(source, text);
        try (var store = VariantStore.open(source, temp.newFolder().toPath(), VariantStoreTest.LIMITS, (a,b) -> {}, () -> {})) {
            int cursor = 0, pages = 0;boolean empty = false;var seen = new HashSet<Integer>();
            do {var page = VariantDetails.read(store, new VariantDetails.Query(0, cursor), () -> {});assertTrue(page.nextColumn() > cursor);assertTrue(page.nextColumn() - cursor <= 64);for (var field : page.fields()) assertTrue(seen.add(field.column()));empty |= page.fields().isEmpty();cursor = page.nextColumn();pages++;}while(cursor < store.schema().columns().size());
            assertEquals(5, pages);assertTrue(empty);assertTrue(seen.contains(store.schema().indexOf("X299")));assertTrue(VariantDetails.read(store, new VariantDetails.Query(0, cursor), () -> {}).fields().isEmpty());
        }
    }
    @Test public void cancellationAndInvalidRowOrCursorNeverProduceADetailPage() throws Exception {
        var source = temp.newFile("cancel.vcf").toPath();Files.write(source, VariantStoreTest.fixture());
        try (var store = VariantStore.open(source, temp.newFolder().toPath(), VariantStoreTest.LIMITS, (a,b) -> {}, () -> {})) {
            assertThrows(CancellationException.class, () -> VariantDetails.read(store, new VariantDetails.Query(0, 0), () -> {throw new CancellationException();}));
            assertThrows(java.io.IOException.class, () -> VariantDetails.read(store, new VariantDetails.Query(store.rows(), 0), () -> {}));assertThrows(java.io.IOException.class, () -> VariantDetails.read(store, new VariantDetails.Query(0, 4096), () -> {}));
            assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Query(-1, 0));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Query(0, 4097));
        }
    }
    @Test public void modelsRejectReorderedMissingOversizedAndOverBudgetFields() {
        var query = new VariantDetails.Query(0, 0);var field = new VariantDetails.Field(1, "literal", false);
        assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Field(0, null, false));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Field(0, "x".repeat(65537), false));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Field(0, "\ud800", false));
        assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Page(query, 1, 10, 0, null, false, List.of()));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Page(query, 1, 10, 2, null, true, List.of(field)));
        assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Page(query, 1, 10, 2, null, false, List.of(field, field)));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Page(query, 1, 10, 2, null, false, List.of(new VariantDetails.Field(2, "x", false))));
        var many = new ArrayList<VariantDetails.Field>();for (int index = 0; index < 33; index++) many.add(new VariantDetails.Field(index, "x".repeat(65536), false));assertThrows(IllegalArgumentException.class, () -> new VariantDetails.Page(query, 1, 64, 33, null, false, many));
        var mutable = new ArrayList<>(List.of(field));var page = new VariantDetails.Page(query, 1, 10, 2, null, false, mutable);mutable.clear();assertEquals(1, page.fields().size());
    }
}
