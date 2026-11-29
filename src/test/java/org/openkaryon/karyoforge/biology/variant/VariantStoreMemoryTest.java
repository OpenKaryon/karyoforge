package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantStoreMemoryTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void oneHundredThousandDistinctRowsAreImportedAndScannedWithoutWholeColumnArrays() throws Exception {
        Path source=temp.newFile("large.vcf").toPath(),cache=temp.newFolder().toPath();String padding="x".repeat(700);
        try(var output=Files.newBufferedWriter(source)) {
            output.write("##fileformat=VCFv4.3\n##INFO=<ID=VALUE,Number=1,Type=Float>\n##INFO=<ID=NOTE,Number=1,Type=String>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n");
            for(int row=0;row<100000;row++)output.write("chr1\t"+(row+1)+"\tid-"+row+"\tA\tC\t.\t.\tVALUE="+row+";NOTE="+row+padding+"\n");
        }
        var limits=new VariantStore.Limits(1024L*1024*1024,256*1024,100000,1024*1024,2);
        try(var store=VariantStore.open(source,cache,limits,(fraction,rows)->{},()->{})) {
            assertEquals(100000,store.rows());assertTrue(Files.size(source)>70*1024*1024);assertFalse(store.indexed(store.schema().indexOf("ID")));assertEquals("id-99999",store.value(99999,store.schema().indexOf("ID"),()->{}));
            var count=new AtomicInteger();store.numbers(store.schema().indexOf("VALUE"),(row,value)->{assertEquals(row,value,0);count.incrementAndGet();},()->{});assertEquals(100000,count.get());
        }
        try(var files=Files.list(cache)){assertEquals(0,files.count());}
    }
}
