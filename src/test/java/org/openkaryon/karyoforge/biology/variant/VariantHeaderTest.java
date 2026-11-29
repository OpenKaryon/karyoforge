package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import static org.junit.Assert.*;

public final class VariantHeaderTest {
    static final String FIXED="#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO";
    static List<String> header(String... declarations) {
        var lines=new ArrayList<String>();lines.add("##fileformat=VCFv4.3");lines.addAll(List.of(declarations));lines.add(FIXED);return lines;
    }
    @Test public void declarationsPreserveQuotedCommasEscapesOrderAndLatestDefinition() throws Exception {
        var header=VariantHeader.parse(header("##INFO=<ID=A,Number=1,Type=String,Description=\"first\">","##INFO=<ID=B,Number=.,Type=Float,Description=\"commas, \\\"quotes\\\" and \\\\slash\">","##INFO=<ID=A,Number=0,Type=Flag,Description=\"latest\">"));
        assertEquals(List.of("A","B"),List.copyOf(header.info().keySet()));assertTrue(header.info().get("A").flag());assertEquals("latest",header.info().get("A").description());
        assertTrue(header.info().get("B").numeric());assertEquals("commas, \"quotes\" and \\slash",header.info().get("B").description());
    }
    @Test public void vepSnpEffAndGenericPackedAnnotationsSelectTheirActualHeaderNames() throws Exception {
        var header=VariantHeader.parse(header("##INFO=<ID=SpliceAI,Number=.,Type=String,Description=\"Format: ALLELE|SYMBOL|DS_AG\">","##INFO=<ID=ANN,Number=.,Type=String,Description=\"Functional annotations: 'Allele | Annotation | Annotation_Impact | Gene_Name'\">","##INFO=<ID=CSQ,Number=.,Type=String,Description=\"VEP. Format: Allele|Consequence|SYMBOL\">"));
        assertEquals("CSQ",header.transcriptAnnotation());assertEquals(List.of("Allele","Annotation","Annotation_Impact","Gene_Name"),header.packed().get("ANN"));
        assertEquals(List.of(),VariantHeader.subfields("Format: bad||names"));assertEquals(List.of(),VariantHeader.subfields("ordinary description"));
        var generic=VariantHeader.parse(header("##INFO=<ID=custom,Number=.,Type=String,Description=\"Format: Gene|Consequence\">"));assertEquals("custom",generic.transcriptAnnotation());
    }
    @Test public void sampleOrderAndAllHeaderCollectionsAreImmutable() throws Exception {
        var lines=header("##INFO=<ID=A,Number=1,Type=String,Description=\"source\">");lines.set(lines.size()-1,FIXED+"\tFORMAT\tZ\tA");var header=VariantHeader.parse(lines);lines.clear();
        assertEquals(List.of("Z","A"),header.samples());assertThrows(UnsupportedOperationException.class,()->header.samples().add("other"));assertThrows(UnsupportedOperationException.class,()->header.info().clear());assertEquals(3,header.lines().size());
        var info=new LinkedHashMap<>(header.info());var copy=new VariantHeader(header.lines(),info,header.format(),header.samples(),header.packed());info.clear();assertTrue(copy.info().containsKey("A"));
    }
    @Test public void malformedColumnHeadersMetadataAttributesAndUnicodeFailClearly() {
        for(List<String> lines:List.of(List.<String>of(),List.of(FIXED),List.of("##fileformat=VCFv4.3",FIXED+"\tFORMAT"),List.of("##fileformat=VCFv4.3",FIXED+"\tFORMAT\tA\tA"),List.of("##fileformat=VCFv4.3",FIXED+"\tFORMAT\t"),List.of("##fileformat=VCFv4.3",FIXED.replace("POS","WRONG"))))assertThrows(IOException.class,()->VariantHeader.parse(lines));
        for(String declaration:List.of("##INFO=<ID=A,Description=\"unclosed>","##INFO=<ID=A,ID=B>","##INFO=<Number=1>","##INFO=<ID=A,Description=\"x\"tail>","##INFO=<ID=bad name>","##INFO=<ID=A,Description=\"nul\0\">","##INFO=<ID=A,Description=\"\ud800\">"))assertThrows(declaration,IOException.class,()->VariantHeader.parse(header(declaration)));
    }
    @Test public void headerAndSchemaBoundsPrecedeLargeMetadataExpansion() throws Exception {
        assertThrows(IOException.class,()->VariantHeader.parse(header("##INFO=<ID=A,Description=\""+"é".repeat(VariantHeader.MAX_BYTES/2)+"\">")));
        assertThrows(IOException.class,()->VariantHeader.parse(java.util.Collections.nCopies(100001,"##x")));
        assertThrows(IOException.class,()->VariantHeader.subfields("Format: "+"x|".repeat(4096)));
        var lines=header();lines.removeLast();for(int index=0;index<4096;index++)lines.add("##INFO=<ID=F"+index+",Number=1,Type=Float>");lines.add(FIXED);
        var parsed=VariantHeader.parse(lines);assertThrows(IOException.class,()->VariantSchema.inference(parsed));lines.add(lines.size()-1,"##INFO=<ID=too_many,Number=1,Type=Float>");assertThrows(IOException.class,()->VariantHeader.parse(lines));
    }
    @Test public void secondaryPrefixExpansionCannotMultiplyAHeaderIntoUnboundedColumnNames() throws Exception {
        String id="LONG".repeat(150000);var header=VariantHeader.parse(header("##INFO=<ID="+id+",Type=String,Description=\"Format: A|B|C|D|E|F|G|H\">"));
        assertTrue(assertThrows(IOException.class,()->VariantSchema.inference(header)).getMessage().contains("combined 4 MiB"));
    }
}
