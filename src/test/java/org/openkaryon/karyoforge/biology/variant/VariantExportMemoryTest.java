package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.*;
import java.io.*;
import java.util.zip.GZIPInputStream;
import static org.junit.Assert.*;

public final class VariantExportMemoryTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void completeLargeVcfAndTsvExportUseBoundedMemoryAndKeepSourceOrder()throws Exception {
        int rows=300_000;long budget=512L*1024*1024;Path source=temp.newFile().toPath();String value="𐐀"+"x".repeat(400);
        try(var writer=Files.newBufferedWriter(source)){writer.write(VariantExportTest.HEADER);for(int row=1;row<=rows;row++)writer.write(VariantExportTest.row(row,value));}
        assertTrue(Files.size(source)>100L*1024*1024);
        try(var store=VariantStore.open(source,temp.newFolder().toPath(),new VariantStore.Limits(budget,1,1,65536,2),(a,b)->{},()->{});var selection=VariantFilter.select("POS > 2",store,budget,()->{})) {
            Path vcf=temp.getRoot().toPath().resolve("full.vcf.gz"),tsv=temp.getRoot().toPath().resolve("full.tsv");
            assertEquals(rows-2,VariantExport.vcf(store,selection,vcf,budget,()->{}).rows());assertTrue(VariantSource.bgzf(vcf));
            try(var input=new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(vcf)),java.nio.charset.StandardCharsets.UTF_8))) {String line;int count=0;while((line=input.readLine())!=null)if(!line.startsWith("#")){assertTrue(line.startsWith("chr1\t"+(count+3)+"\t"));count++;}assertEquals(rows-2,count);}
            assertEquals(rows-2,VariantExport.tsv(store,selection,null,new int[]{store.schema().indexOf("T"),1},tsv,budget,()->{}).rows());
            try(var input=Files.newBufferedReader(tsv)){assertEquals("T\tPOS",input.readLine());String line;int count=0;while((line=input.readLine())!=null){assertEquals(value+"\t"+(count+3),line);count++;}assertEquals(rows-2,count);}
        }
    }
}
