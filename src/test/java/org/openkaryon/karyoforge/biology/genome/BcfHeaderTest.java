package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class BcfHeaderTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static final String HEADER="##fileformat=VCFv4.2\n##contig=<ID=chr1,length=1000000>\n#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n";
    private static byte[] encoded(String text) {
        byte[] bytes=(text+'\0').getBytes(StandardCharsets.UTF_8);var out=ByteBuffer.allocate(9+bytes.length).order(ByteOrder.LITTLE_ENDIAN);
        return out.put(new byte[]{'B','C','F',2,2}).putInt(bytes.length).put(bytes).array();
    }
    private static BcfHeader read(byte[] bytes) throws IOException {return BcfHeader.read(new ByteArrayInputStream(bytes),()->{});}
    @Test public void actualCohortHeaderKeepsFirstThirtyTwoSamplesAndSparseContigIndexes() throws Exception {
        var cohort=BcfTestData.first(BcfTestData.fixture(temp.newFolder().toPath(),"cohort",false)).header();
        assertEquals(40,cohort.sourceSamples());assertEquals(32,cohort.header().getNGenotypeSamples());
        var sparse=BcfTestData.first(BcfTestData.fixture(temp.newFolder().toPath(),"sparse",false)).header();
        assertEquals(7,sparse.contigs().getIndex("chr1"));assertEquals(29,sparse.contigs().getIndex("chr2"));
    }
    @Test public void wrongMagicLegacyVersionTruncationAndOversizedHeadersFailBeforeDecoding() throws Exception {
        for(int offset:new int[]{0,3,4}) {byte[] bytes=encoded(HEADER);bytes[offset]^=1;assertThrows(IOException.class,()->read(bytes));}
        assertThrows(IOException.class,()->read(new byte[8]));
        for(int size:new int[]{-1,0,BcfHeader.MAX_BYTES+1}) {
            byte[] bytes=encoded(HEADER);ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(5,size);assertThrows(IOException.class,()->read(bytes));
        }
        byte[] bytes=encoded(HEADER);assertThrows(IOException.class,()->read(java.util.Arrays.copyOf(bytes,bytes.length-1)));
    }
    @Test public void strictUtf8NulAndSampleColumnStructureAreRequired() throws Exception {
        byte[] noNul=encoded(HEADER);noNul[noNul.length-1]='x';assertThrows(IOException.class,()->read(noNul));
        byte[] utf8=encoded(HEADER);utf8[15]=(byte)255;assertThrows(IOException.class,()->read(utf8));
        for(String invalid:new String[]{HEADER.replace("chr1","chr\0one"),HEADER.replace("#CHROM","#MISSING"),HEADER+"#CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO\n",HEADER.replace("\tINFO\n","\tINFO\tFORMAT\n")})assertThrows(IOException.class,()->read(encoded(invalid)));
        assertThrows(IOException.class,()->read(encoded(HEADER.replace("length=1000000","length=1000000,IDX=100001"))));
    }
    @Test public void aliasesRestoreOnlyCompleteSchemaKeysAndNeverLiteralDataOrRealPrefixKeys() {
        var codec=new BcfPreviewCodec(Map.of("AD","KF_PREVIEW_AD_1","PL","KF_PREVIEW_PL"));
        assertEquals("chr1\t1\tKF_PREVIEW_AD_1\tA\tC\t.\tAD\tAD=.,5;REAL=KF_PREVIEW_AD_1;K=value\tGT:AD:PL\t0/1:.,5:9,.,1",
                codec.restore("chr1\t1\tKF_PREVIEW_AD_1\tA\tC\t.\tKF_PREVIEW_AD_1\tKF_PREVIEW_AD_1=.,5;REAL=KF_PREVIEW_AD_1;K=value\tGT:KF_PREVIEW_AD_1:KF_PREVIEW_PL\t0/1:.,5:9,.,1"));
        assertEquals("chr1\t1\t.\tA\tC\t.\tPASS\tK=value",codec.restore("chr1\t1\t.\tA\tC\t.\tPASS\tK=value"));
        assertEquals("chr1\t1\t.\tA\tC\t.\tPASS\tNOTE=KF_PREVIEW_AD_1",codec.restore("chr1\t1\t.\tA\tC\t.\tPASS\tNOTE=KF_PREVIEW_AD_1"));
    }
    @Test public void cancellationIsCheckedBeforeReadingHeaderBytes() {
        assertThrows(CancellationException.class,()->BcfHeader.read(new ByteArrayInputStream(encoded(HEADER)),()->{throw new CancellationException();}));
    }
}
