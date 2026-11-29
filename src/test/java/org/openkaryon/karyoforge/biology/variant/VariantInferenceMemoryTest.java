package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantInferenceMemoryTest {
    @Test public void twentyThousandDistinctRowsAreInferredWithoutRetainingTheirStrings() throws Exception {
        var header=VariantHeader.parse(VariantHeaderTest.header("##INFO=<ID=VALUE,Number=.,Type=String>","##INFO=<ID=NOTE,Number=1,Type=String>"));var inference=VariantSchema.inference(header);String padding="a".repeat(6000);
        for(int row=0;row<20000;row++)inference.accept("chr1\t"+(row+1)+"\tid-"+row+"\tA\tC\t.\t.\tVALUE="+row+";NOTE="+row+padding,()->{});
        var schema=inference.finish();assertEquals(20000,inference.rows());assertEquals(VariantSchema.Kind.NUMBER,schema.columns().get(schema.indexOf("VALUE")).kind());assertEquals(VariantSchema.Kind.TEXT,schema.columns().get(schema.indexOf("NOTE")).kind());
        assertThrows(IllegalStateException.class,()->inference.accept("ignored",()->{}));
    }
    @Test public void iteratorDoesNotConsumeARecordBeyondTheInferenceWindow() throws Exception {
        var count=new AtomicInteger();Iterable<String> input=()->new Iterator<>() {
            public boolean hasNext(){return true;}
            public String next(){if(count.incrementAndGet()>20000)throw new AssertionError("Read beyond inference window");return "chr1\t1\t.\tA\tC\t.\t.\t.";}
        };
        var schema=VariantSchema.build(VariantHeader.parse(VariantHeaderTest.header()),input,()->{});assertEquals(20000,count.get());assertEquals(7,schema.columns().size());
    }
}
