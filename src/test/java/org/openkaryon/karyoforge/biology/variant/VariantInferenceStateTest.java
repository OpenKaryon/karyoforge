package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.io.IOException;
import java.util.List;
import static org.junit.Assert.*;

public final class VariantInferenceStateTest {
    private List<String> lines() throws Exception {return new String(VariantStoreTest.fixture(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();}
    @Test public void restoredCountersContinueInferenceWithIdenticalColumnsAndNullableValues() throws Exception {
        var lines=lines();var header=VariantHeader.parse(lines.stream().filter(line->line.startsWith("#")).toList());var rows=lines.stream().filter(line->!line.startsWith("#")).toList();var first=VariantSchema.inference(header);first.accept(rows.get(0),()->{});first.accept(rows.get(1),()->{});
        var restored=VariantSchema.restore(header,first.state());restored.accept(rows.get(2),()->{});restored.accept(rows.get(3),()->{});var expected=VariantSchema.build(header,rows,()->{});var actual=restored.finish();assertEquals(expected.columns(),actual.columns());for(String row:rows)assertArrayEquals(expected.parse(row,()->{}).values(),actual.parse(row,()->{}).values());
    }
    @Test public void snapshotArraysCannotChangeTheOwnedInferenceState() throws Exception {
        var header=VariantHeader.parse(List.of("##fileformat=VCFv4.3","#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO"));var inference=VariantSchema.inference(header);inference.accept("chr1\t1\t.\tA\tC\t.\t.\t.",()->{});var state=inference.state();var exposed=state.present();exposed[0]=Long.MAX_VALUE;assertEquals(1,VariantSchema.restore(header,state).rows());assertEquals(1,state.present()[0]);
    }
    @Test public void malformedOrOverflowingCounterStatesFailBeforeTheyCanSetColumnTypes() throws Exception {
        var header=VariantHeader.parse(List.of("##fileformat=VCFv4.3","#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO"));
        for(var state:List.of(new VariantSchema.InferenceState(-1,new long[7],new long[7],new long[7]),new VariantSchema.InferenceState(20001,new long[7],new long[7],new long[7]),new VariantSchema.InferenceState(0,new long[8],new long[7],new long[7]),new VariantSchema.InferenceState(0,new long[7],new long[]{Long.MAX_VALUE,0,0,0,0,0,0},new long[]{Long.MAX_VALUE,0,0,0,0,0,0})))assertThrows(IOException.class,()->VariantSchema.restore(header,state));
    }
}
