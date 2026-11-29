package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantSchemaTest {
    static List<String> fixture() throws Exception {try(var in=VariantSchemaTest.class.getResourceAsStream("/variant/annotated.vcf")){assertNotNull(in);return new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();}}
    static List<String> rows() throws Exception {return fixture().stream().filter(line->!line.startsWith("#")).toList();}
    static VariantHeader header() throws Exception {return VariantHeader.parse(fixture().stream().filter(line->line.startsWith("#")).toList());}
    static VariantSchema schema() throws Exception {return VariantSchema.build(header(),rows(),()->{});}
    private static String value(VariantSchema schema,VariantSchema.Row row,String name){int index=schema.indexOf(name);assertTrue(name,index>=0);return row.values()[index];}
    @Test public void realAnnotationDeclarationsProduceDistinctTypedInfoTranscriptSampleAndDerivedColumns() throws Exception {
        var schema=schema();assertEquals(VariantSchema.Kind.NUMBER,schema.columns().get(schema.indexOf("gnomADe_AF")).kind());assertTrue(schema.undecided(schema.indexOf("INFO/gnomADe_AF")));
        for(String name:List.of("INFO/CHROM","S1:GT","S1:DP","S1:GQ","S1:AD","S1:AF","PolyPhen_score","gnomAD_max_AF","SpliceAI_max","S1:Zygosity","S1:VAF","S2:Zygosity"))assertTrue(name,schema.indexOf(name)>=0);
        assertEquals(VariantSchema.Kind.TEXT,schema.columns().get(schema.indexOf("PolyPhen")).kind());assertTrue(schema.columns().get(schema.indexOf("PolyPhen_score")).derived());
    }
    @Test public void selectedManeTranscriptControlsGeneAnnotationsAndExactSourceSpelling() throws Exception {
        var schema=schema();var first=schema.parse(rows().getFirst(),()->{});assertEquals("GENE_B",value(schema,first,"SYMBOL"));assertEquals("NM_1",value(schema,first,"MANE_SELECT"));assertTrue(first.note(),first.note().contains("transcript 2 of 2 (MANE_SELECT)"));
        assertEquals("p.Gly1=",value(schema,first,"HGVSp"));assertEquals("0.003",value(schema,first,"gnomAD_max_AF"));assertEquals("0.2",value(schema,first,"SpliceAI_max"));
        assertEquals("true",value(schema,first,"FLAG"));assertEquals("literal",value(schema,first,"INFO/CHROM"));assertEquals("one;two=three",value(schema,first,"NOTE"));
        assertEquals("benign",value(schema,first,"PolyPhen"));assertEquals("0.01",value(schema,first,"PolyPhen_score"));assertEquals("het",value(schema,first,"S1:Zygosity"));assertEquals("0.3333",value(schema,first,"S1:VAF"));
        var second=schema.parse(rows().get(1),()->{});assertEquals("6.84182e-07",value(schema,second,"gnomAD_max_AF"));assertEquals("0.968",value(schema,second,"PolyPhen_score"));assertEquals("0.6667",value(schema,second,"S1:VAF"));assertEquals("p.Gly%3D",value(schema,second,"NOTE"));
    }
    @Test public void missingCallsAndSecondaryFieldsWithoutMatchingGenesStayExplicit() throws Exception {
        var schema=schema();var third=schema.parse(rows().get(2),()->{});assertEquals("0.25",value(schema,third,"SpliceAI_max"));assertEquals("hemi",value(schema,third,"S1:Zygosity"));assertNull(value(schema,third,"gnomAD_max_AF"));
        var fourth=schema.parse(rows().getLast(),()->{});assertNull(value(schema,fourth,"S1:Zygosity"));assertEquals("partial",value(schema,fourth,"S2:Zygosity"));assertNull(value(schema,fourth,"S1:VAF"));
    }
    @Test public void canonicalThenPickThenFirstAndMissingManeValuesChooseTheActualTranscript() throws Exception {
        var header=VariantHeader.parse(VariantHeaderTest.header("##INFO=<ID=CSQ,Number=.,Type=String,Description=\"Format: SYMBOL|MANE_SELECT|CANONICAL|PICK\">"));
        var schema=VariantSchema.build(header,List.of(),()->{});
        for(String[] test:new String[][]{{"A|.||1,B||YES|","B"},{"A||||,B|||1","B"},{"A||||,B||||","A"},{"A|NM_1||,B||YES|1","A"}}) {
            var row=schema.parse("chr1\t1\t.\tA\tC\t.\t.\tCSQ="+test[0],()->{});assertEquals(test[1],value(schema,row,"SYMBOL"));
        }
        var unmarked=VariantSchema.build(VariantHeader.parse(VariantHeaderTest.header("##INFO=<ID=ANN,Type=String,Description=\"'Allele|Annotation|Annotation_Impact|Gene_Name'\">")),List.of(),()->{});
        assertTrue(unmarked.warning().contains("first transcript"));assertEquals("ANN",unmarked.transcriptField());
    }
    @Test public void sourceAndDerivedNameCollisionsAreUniqueAndDoNotRedirectSampleCalculations() throws Exception {
        var header=VariantHeader.parse(VariantHeaderTest.header("##INFO=<ID=CSQ,Type=String,Description=\"Format: S1:GT|S1:AD|PolyPhen|PolyPhen_score|SYMBOL|SYMBOL\">","##FORMAT=<ID=GT,Type=String>","##FORMAT=<ID=AD,Type=Integer>"));
        var lines=new ArrayList<>(header.lines());lines.set(lines.size()-1,VariantHeaderTest.FIXED+"\tFORMAT\tS1");header=VariantHeader.parse(lines);
        String row="chr1\t1\t.\tA\tC\t.\t.\tCSQ=wrong|wrong|label(0.9)|literal|GENE|OTHER\tGT:AD\t0/1:10,5";
        var schema=VariantSchema.build(header,List.of(row),()->{});assertEquals(schema.columns().size(),schema.columns().stream().map(column->column.name().toLowerCase(java.util.Locale.ROOT)).distinct().count());
        var parsed=schema.parse(row,()->{});assertEquals("0/1",value(schema,parsed,"S1:GT_2"));assertEquals("het",value(schema,parsed,"S1:Zygosity"));assertEquals("0.3333",value(schema,parsed,"S1:VAF"));assertEquals("0.9",value(schema,parsed,"PolyPhen_score_2"));
    }
    @Test public void firstSixteenSamplesRetainHeaderOrderAndOnlySupportedFormatKeys() throws Exception {
        var lines=VariantHeaderTest.header("##FORMAT=<ID=GT,Type=String>","##FORMAT=<ID=AD,Type=Integer>","##FORMAT=<ID=PL,Type=Integer>");
        String names=java.util.stream.IntStream.range(0,17).mapToObj(index->"S"+(17-index)).collect(java.util.stream.Collectors.joining("\t"));lines.set(lines.size()-1,VariantHeaderTest.FIXED+"\tFORMAT\t"+names);
        String values=java.util.stream.IntStream.range(0,17).mapToObj(index->index+"/"+index+":10,5:1,2,3").collect(java.util.stream.Collectors.joining("\t"));String row="chr1\t1\t.\tA\tC\t.\t.\t.\tGT:AD:PL\t"+values;
        var schema=VariantSchema.build(VariantHeader.parse(lines),List.of(row),()->{});assertEquals(-1,schema.indexOf("S1:GT"));assertEquals(-1,schema.indexOf("S17:PL"));assertEquals("15/15",value(schema,schema.parse(row,()->{}),"S2:GT"));assertEquals("0/0",value(schema,schema.parse(row,()->{}),"S17:GT"));
    }
    @Test public void rowValuesAreDefensiveAndSingleColumnReadsAgreeWithWholeRows() throws Exception {
        var schema=schema();var parsed=schema.parse(rows().getFirst(),()->{});String[] exposed=parsed.values();exposed[0]="changed";assertEquals("chr1",parsed.values()[0]);
        for(int column=0;column<schema.columns().size();column++)assertEquals(schema.columns().get(column).name(),parsed.values()[column],schema.value(rows().getFirst(),column,()->{}));
        assertThrows(IndexOutOfBoundsException.class,()->schema.value(rows().getFirst(),-1,()->{}));
    }
    @Test public void formatIdentifiersRemainCaseSensitiveWhileDisplayColumnLookupIsInsensitive() throws Exception {
        var lines=VariantHeaderTest.header("##FORMAT=<ID=GT,Type=String>","##FORMAT=<ID=gt,Type=String>");lines.set(lines.size()-1,VariantHeaderTest.FIXED+"\tFORMAT\tS1");
        String row="chr1\t1\t.\tA\tC\t.\t.\t.\tgt:GT\t1/1:0/1";var schema=VariantSchema.build(VariantHeader.parse(lines),List.of(row),()->{});
        var parsed=schema.parse(row,()->{});assertEquals("0/1",value(schema,parsed,"s1:gt"));assertEquals("het",value(schema,parsed,"S1:Zygosity"));
    }
    @Test public void cancellationOrMalformedRowsCannotPartiallyUpdateTypeInference() throws Exception {
        var checks=new AtomicInteger();VariantSchema.inference(header()).accept(rows().getFirst(),checks::incrementAndGet);int last=checks.get();var failed=VariantSchema.inference(header());checks.set(0);
        assertThrows(CancellationException.class,()->failed.accept(rows().getFirst(),()->{if(checks.incrementAndGet()==last)throw new CancellationException();}));assertEquals(0,failed.rows());assertTrue(failed.finish().undecided(failed.finish().indexOf("gnomADe_AF")));
        assertThrows(IOException.class,()->failed.accept("chr1\tbad",()->{}));assertEquals(0,failed.rows());
        failed.accept(rows().getFirst(),()->{});assertEquals(1,failed.rows());
    }
    @Test public void malformedColumnsDuplicateInfoInvalidUnicodeAndCompoundExpansionFail() throws Exception {
        var schema=schema();String row=rows().getFirst();
        for(String invalid:List.of(row+"\textra",row.replace(";FLAG;",";FLAG;FLAG;"),row.replace("model-one","nul\0"),row.replace("model-one","bad\ud800")))assertThrows(IOException.class,()->schema.parse(invalid,()->{}));
        var small=VariantSchema.build(VariantHeader.parse(VariantHeaderTest.header("##INFO=<ID=CSQ,Type=String,Description=\"Format: SYMBOL|Consequence\">")),List.of(),()->{});
        assertThrows(IOException.class,()->small.parse("chr1\t1\t.\tA\tC\t.\t.\tCSQ="+"x|".repeat(65536),()->{}));
        assertThrows(IOException.class,()->small.parse("x".repeat(VariantRecord.MAX_BYTES+1),()->{}));
    }
    @Test public void emptyColumnKindsCanBeResolvedWithoutMovingDerivedOrSourceColumns() throws Exception {
        var schema=schema();var kinds=schema.columns().stream().map(VariantSchema.Column::kind).toArray(VariantSchema.Kind[]::new);int index=schema.indexOf("INFO/gnomADe_AF");kinds[index]=VariantSchema.Kind.NUMBER;
        var settled=schema.resolved(kinds);assertEquals(schema.columns().stream().map(VariantSchema.Column::name).toList(),settled.columns().stream().map(VariantSchema.Column::name).toList());assertFalse(settled.undecided(index));assertEquals(VariantSchema.Kind.NUMBER,settled.columns().get(index).kind());
        assertArrayEquals(schema.parse(rows().getFirst(),()->{}).values(),settled.parse(rows().getFirst(),()->{}).values());assertThrows(IllegalArgumentException.class,()->schema.resolved(new VariantSchema.Kind[0]));
    }
}
