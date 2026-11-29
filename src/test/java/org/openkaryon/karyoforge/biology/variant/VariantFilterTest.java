package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantFilterTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    static final String HEADER = "##fileformat=VCFv4.3\n##INFO=<ID=N,Number=.,Type=Float>\n##INFO=<ID=T,Number=1,Type=String>\n##INFO=<ID=CLNSIG,Number=1,Type=String>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
    static final String SOURCE = HEADER + "chr1\t1\tid-A\tA\tC\t.\tPASS\tN=0.1,0.3;T=Alpha_beta&gamma;CLNSIG=Benign/Likely_benign\n"
            + "chr1\t2\tid-B\tG\tT\t2\tLow;Other\tN=.;T=delta;CLNSIG=Pathogenic/Likely_pathogenic\n"
            + "chr2\t3\t.\tA\tG\t3\t.\tN=0.01;T=EPSILON\n"
            + "chr2\t4\t.\tC\tG\t4\tPASS\tN=Infinity;T=.;CLNSIG=.\n"
            + "chr3\t5\tid-E\tA\tT\t5\tPASS\tN=NaN\n";
    VariantStore store(boolean fallback) throws Exception {
        Path source = temp.newFile().toPath();Files.writeString(source, SOURCE);return VariantStore.open(source, temp.newFolder().toPath(), new VariantStore.Limits(1024*1024, fallback ? 1 : 65536, 100, 4096, 2), (fraction, rows) -> {}, () -> {});
    }
    static List<Integer> rows(VariantStore store, String expression) throws Exception {
        try (var selection = VariantFilter.select(expression, store, 1024*1024, () -> {})) {var result = new ArrayList<Integer>();selection.scan(result::add, () -> {});assertEquals(selection.handle().matches(), result.size());assertArrayEquals(result.stream().mapToInt(Integer::intValue).toArray(), selection.page(0, 200, () -> {}));return result;}
    }
    @Test public void booleanPrecedenceAliasesAndNestedNegationMatchTheCompleteDomain() throws Exception {
        try (var store = store(false)) {
            assertEquals(List.of(0,1,2,3,4), rows(store, ""));assertEquals(List.of(0,2), rows(store, "POS = 1 or POS = 3 and CHROM = chr2"));
            assertEquals(List.of(2), rows(store, "(POS = 1 | POS = 3) & CHROM = chr2"));assertEquals(List.of(1,3,4), rows(store, "! (POS = 1 || POS = 3)"));assertEquals(List.of(0), rows(store, "not not not POS != 1"));
        }
    }
    @Test public void dictionaryAndSourceFallbackGiveIdenticalCaseNormalizedListAndRegexMatches() throws Exception {
        for (boolean fallback : List.of(false,true)) try (var store = store(fallback)) {
            assertEquals(List.of(0), rows(store, "t = 'ALPHA BETA'"));assertEquals(List.of(0), rows(store, "T in (unrelated, gamma)"));assertEquals(List.of(1,2), rows(store, "T not in (alpha_beta, gamma)"));
            assertEquals(List.of(0), rows(store, "CLNSIG = 'likely benign'"));assertEquals(List.of(1), rows(store, "FILTER = Other"));assertEquals(List.of(0,1), rows(store, "T contains a"));assertEquals(List.of(2), rows(store, "T not contains a"));
            assertEquals(List.of(0,2), rows(store, "T ~ '^(Alpha|eps)'"));assertEquals(List.of(1), rows(store, "T !~ '^(Alpha|eps)'"));assertEquals(List.of(0), rows(store, "`INFO/T` == gamma"));
        }
    }
    @Test public void missingNumericListsAndInfinitiesFollowTypedSourceSemantics() throws Exception {
        try (var store = store(false)) {
            assertEquals(List.of(0,3), rows(store, "N >= 0.2"));assertEquals(List.of(1,4), rows(store, "N is missing"));assertEquals(List.of(0,2,3), rows(store, "N is not empty"));
            assertEquals(List.of(2), rows(store, "N in (0.01,0.2)"));assertEquals(List.of(0,3), rows(store, "N not in (0.01)"));assertEquals(List.of(3), rows(store, "N = Infinity"));assertEquals(List.of(), rows(store, "N = NaN"));
            assertEquals(List.of(3,4), rows(store, "T is missing"));assertEquals(List.of(0,1,2), rows(store, "T is not missing"));assertEquals(List.of(1,2,3,4), rows(store, "not T = gamma"));assertEquals(List.of(), rows(store, "T = '.'"));
        }
    }
    @Test public void allBranchesAreTypeCheckedBeforeAnyDataReadOrShortCircuit() throws Exception {
        try (var store = store(false)) {
            Path numeric = store.operationFile(store.schema().indexOf("POS") + ".num");Files.write(numeric,new byte[]{1});
            var unknown = assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.select("POS < 0 and unknown = yes", store, 65536, () -> {}));assertTrue(unknown.getMessage().contains("no column unknown"));assertEquals(12,unknown.position());
            assertTrue(assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.check(VariantFilter.parse("T < 3"),store.schema())).getMessage().contains("T is text"));
            assertTrue(assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.check(VariantFilter.parse("N = rare"),store.schema())).getMessage().contains("not a number"));
            assertTrue(assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.check(VariantFilter.parse("N contains a"),store.schema())).getMessage().contains("N is a number"));
            assertTrue(assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.check(VariantFilter.parse("T ~ '['"),store.schema())).getMessage().contains("Invalid regular expression"));
        }
    }
    @Test public void syntaxDiagnosticsAndAllParserAllocationBoundsAreExplicit() throws Exception {
        for (String text : List.of("T HIGH", "(T = a", "T in ()", "T not a", "T is absent", "T =", "T = 'open", "T = a garbage")) assertNotNull(assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.parse(text)).getMessage());
        for (String text : List.of(" ".repeat(65537),"é".repeat(32769),"\ud800","not ".repeat(65)+"T=a","(".repeat(65)+"T=a"+")".repeat(65),"T in ("+"a,".repeat(1024)+"a)","T=a or ".repeat(1366)+"T=a")) assertThrows(VariantFilter.SyntaxError.class, () -> VariantFilter.parse(text));
        assertEquals(List.of("T","INFO/N"),new ArrayList<>(VariantFilter.columns(VariantFilter.parse("T=a and INFO/N < 1 or T=b"))));assertThrows(UnsupportedOperationException.class,()->VariantFilter.columns(VariantFilter.parse("T=a")).add("other"));
    }
    @Test public void failedCancelledAndBudgetLimitedFiltersRetainPreviousSelectionAndRemoveTheirTemps() throws Exception {
        try (var store = store(false);var accepted = VariantFilter.select("T=gamma",store,65536,()->{})) {
            var before = files(store);assertThrows(IOException.class,()->VariantFilter.select("POS > 0",store,1,()->{}));assertEquals(before,files(store));
            var checks = new AtomicInteger();assertThrows(CancellationException.class,()->VariantFilter.select("not (T=gamma or POS=2)",store,65536,()->{if(checks.incrementAndGet()>30)throw new CancellationException();}));assertEquals(before,files(store));assertArrayEquals(new int[]{0},accepted.page(0,200,()->{}));
        }
    }
    static List<String> files(VariantStore store) throws Exception {try(var files=Files.list(store.operationHandle().directory())){return files.map(path->path.getFileName().toString()).sorted().toList();}}
}
