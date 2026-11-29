package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.process.OwnedJavaProcess;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public final class VariantDetailsRuntimeTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Path source(String kind) throws Exception {var file = temp.newFile("details-" + UUID.randomUUID() + "." + kind).toPath();byte[] bytes = VariantStoreTest.fixture();if (kind.equals("gz")) try (var stream = new java.util.zip.GZIPOutputStream(Files.newOutputStream(file))) {stream.write(bytes);}else if (kind.equals("bgzf")) Files.write(file, VariantStoreTest.block(bytes));else Files.write(file, bytes);return file;}
    private VariantRuntime.Session open(Path source) throws Exception {return VariantRuntime.open(source, temp.newFolder().toPath(), VariantStoreTest.LIMITS, Duration.ofSeconds(30), (a,b) -> {}, () -> {});}
    private void close(VariantRuntime.Session session) throws Exception {session.close();session.disposal().toCompletableFuture().get(10, TimeUnit.SECONDS);assertEquals(0, OwnedJavaProcess.activeChildren());}
    @Test public void actualWorkersReturnCompleteHiddenFieldsForPlainGzipAndBgzfSources() throws Exception {
        for (String kind : List.of("vcf", "gz", "bgzf")) {Path source = source(kind);byte[] before = Files.readAllBytes(source);var session = open(source);
            try {for (int row = 0; row < session.summary().rows(); row++) {var page = session.details(new VariantDetails.Query(row, 0), () -> {});assertEquals(row, page.query().row());assertEquals(session.summary().columns().size(), page.nextColumn());assertTrue(page.fields().stream().anyMatch(field -> session.summary().columns().get(field.column()).name().equals("ID")));if (row == 0) {assertTrue(page.note().contains("MANE_SELECT"));assertTrue(page.fields().stream().anyMatch(field -> field.value().equals("GENE_B")));}}assertArrayEquals(before, Files.readAllBytes(source));}finally {close(session);}
        }
    }
    @Test public void invalidSourceCoordinatesAndChangedSourceAreRejectedAndTheSessionRemainsOwned() throws Exception {
        Path source = source("vcf");var session = open(source);try {
            assertThrows(IllegalArgumentException.class, () -> session.details(new VariantDetails.Query(4, 0), () -> {}));assertThrows(IllegalArgumentException.class, () -> session.details(new VariantDetails.Query(0, 4096), () -> {}));assertEquals(0, OwnedJavaProcess.activeChildren());
            assertEquals(0, session.details(new VariantDetails.Query(0, 0), () -> {}).query().row());Files.writeString(source, "changed");assertThrows(java.io.IOException.class, () -> session.details(new VariantDetails.Query(0, 0), () -> {}));assertEquals(0, OwnedJavaProcess.activeChildren());
        }finally {close(session);}
    }
    @Test public void activeCancellationAndClosingTerminateOnlyTheirOwnedDetailChild() throws Exception {
        for (boolean closing : List.of(false, true)) {var session = open(source("vcf"));var observed = new AtomicBoolean();try {
            assertThrows(CancellationException.class, () -> session.details(new VariantDetails.Query(0, 0), () -> {if (OwnedJavaProcess.activeChildren() > 0) {observed.set(true);if (closing) session.close();else throw new CancellationException();}}));assertTrue(observed.get());assertEquals(0, OwnedJavaProcess.activeChildren());if (!closing) assertEquals(1, session.details(new VariantDetails.Query(1, 0), () -> {}).query().row());
        }finally {close(session);}}
    }
    @Test public void largeUnicodeDetailPagesKeepTheParentBoundedAndEveryFieldReachable() throws Exception {
        var source = temp.newFile("large.vcf").toPath();String value = "é🙂".repeat(11000);
        try (var writer = Files.newBufferedWriter(source)) {writer.write("##fileformat=VCFv4.3\n");for (int column = 0; column < 64; column++) writer.write("##INFO=<ID=X" + column + ",Number=1,Type=String>\n");writer.write("#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t1\t.\tA\tG\t.\t.\t");for (int column = 0; column < 64; column++) {if (column > 0) writer.write(';');writer.write("X" + column + "=" + value);}writer.write('\n');}
        assertTrue(Files.size(source) > 4 * 1024 * 1024);var session = open(source);
        try {int cursor = 0, clipped = 0, pages = 0;var seen = new HashSet<Integer>();
            while (cursor < session.summary().columns().size()) {var page = session.details(new VariantDetails.Query(0, cursor), () -> {});assertTrue(page.nextColumn() > cursor);assertTrue(page.fields().stream().mapToLong(field -> VariantWire.bytes(field.value())).sum() <= VariantDetails.MAX_TEXT_BYTES);for (var field : page.fields()) {assertTrue(seen.add(field.column()));if (field.clipped()) clipped++;assertTrue(java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(field.value()));if (field.column() >= 7) {assertTrue(field.clipped());assertTrue(value.startsWith(field.value()));assertTrue(VariantWire.bytes(field.value()) <= 65536);}}cursor = page.nextColumn();pages++;}
            assertEquals(64, clipped);assertEquals(68, seen.size());assertEquals(2, pages);
        }finally {close(session);}
    }
    @Test public void anExpiredDeadlineDoesNotInvalidateTheAcceptedSource() throws Exception {
        var session = open(source("vcf"));try {assertTrue(assertThrows(java.io.IOException.class, () -> session.details(new VariantDetails.Query(0, 0), Duration.ofNanos(1), () -> {})).getMessage().contains("deadline"));assertEquals(0, OwnedJavaProcess.activeChildren());assertEquals(2, session.details(new VariantDetails.Query(2, 0), () -> {}).query().row());}finally {close(session);}
    }
}
