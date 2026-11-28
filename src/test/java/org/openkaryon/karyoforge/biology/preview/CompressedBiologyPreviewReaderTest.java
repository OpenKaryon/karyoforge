package org.openkaryon.karyoforge.biology.preview;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.openkaryon.karyoforge.data.preview.CompressedPreviewFixtures;
import org.openkaryon.karyoforge.data.preview.PreviewReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import static org.junit.Assert.*;

public final class CompressedBiologyPreviewReaderTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    @Test public void everyBiologicalRecordFormatWorksThroughBothCompressedTransports() throws Exception {
        String[] formats={"fa","fq","vcf","gff3","gtf","bed"};
        String[] sources={">seq literal description\nACGT\n","@seq\nACGT\n+\n!!!!\n",
                "##fileformat=VCFv4.3\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\nchr1\t0004\t.\tA\tC\t.\tPASS\t.\n",
                "##gff-version 3\nchr1\ts\tgene\t0001\t9\t.\t+\t.\tNote=literal%20value\n##FASTA\n>embedded\nACGT\n",
                "# original GTF\nchr1\ts\texon\t0004\t9\t.\t+\t0\tgene_id \"g1\";\n",
                "track name=literal\nchr1\t0\t9\tinterval\n"};
        PreviewReader[] readers={new FastaPreviewReader(),new FastqPreviewReader(),new VcfPreviewReader(),
                new AnnotationPreviewReader(AnnotationPreviewReader.Format.GFF),new AnnotationPreviewReader(AnnotationPreviewReader.Format.GTF),new AnnotationPreviewReader(AnnotationPreviewReader.Format.BED)};
        for(int index=0;index<formats.length;index++)for(boolean bgzf:new boolean[]{false,true}){
            byte[] source=sources[index].getBytes(StandardCharsets.UTF_8);
            byte[] packed=bgzf?CompressedPreviewFixtures.bgzf(source,7):CompressedPreviewFixtures.gzip(source);
            var path=files.newFile("owned-"+index+"."+formats[index]+(bgzf?".bgzip":".gz")).toPath();Files.write(path,packed);
            var page=readers[index].read(path,null,()->{});
            assertEquals(formats[index],1,page.rows().size());assertNull(page.next());
            assertEquals(bgzf?"BGZF block seek":"Gzip sequential decompression",page.accessMode());
            assertArrayEquals(packed,Files.readAllBytes(path));
            if(index==2)assertEquals("0004",page.rows().getFirst().values().get(1));
            if(index==3){assertEquals("0001",page.rows().getFirst().values().get(3));assertTrue(page.warnings().toString().contains("Embedded GFF FASTA"));}
            if(index==4)assertEquals("gene_id \"g1\";",page.rows().getFirst().values().get(8));
            if(index==5)assertEquals("0",page.rows().getFirst().values().get(1));
        }
    }
}
