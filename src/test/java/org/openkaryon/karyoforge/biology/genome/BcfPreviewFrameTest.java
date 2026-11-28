package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CancellationException;
import static org.junit.Assert.*;

public final class BcfPreviewFrameTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private BcfTestData.Record first(String name) throws Exception {return BcfTestData.first(BcfTestData.fixture(temp.newFolder().toPath(),name,false));}
    @Test public void vectorsAndUtf8AreBoundedBeforeSemanticAllocation() throws Exception {
        var info=first("long-info");var variant=info.decoded();assertTrue(info.preview().valuesLimited());
        assertEquals(4096,variant.getAttributeAsIntList("IV",-1).size());assertEquals(4095,(int)variant.getAttributeAsIntList("IV",-1).getLast());
        assertTrue(variant.getID().getBytes(StandardCharsets.UTF_8).length<=256);assertFalse(variant.getID().contains("�"));
        assertTrue(variant.getAttributeAsString("NOTE","").getBytes(StandardCharsets.UTF_8).length<=4096);assertFalse(variant.getAttributeAsString("NOTE","").contains("�"));
        var format=first("long-format");var decoded=format.decoded();assertTrue(format.preview().valuesLimited());
        assertEquals(4096,((List<?>)decoded.getGenotype(0).getExtendedAttribute("IV")).size());
        assertEquals("[1, null, -128]",decoded.getGenotype(1).getExtendedAttribute("IV").toString());
        String text=decoded.getGenotype(0).getExtendedAttribute("ST").toString();assertTrue(text.getBytes(StandardCharsets.UTF_8).length<=4096);assertFalse(text.contains("�"));
    }
    @Test public void omittedCohortColumnsDoNotExpandVendorGenotypeCollections() throws Exception {
        var record=first("cohort");var decoded=record.decoded();assertEquals(32,record.preview().samples());assertEquals(32,decoded.getNSamples());
        assertEquals(3,((List<?>)decoded.getGenotype(0).getExtendedAttribute("IV")).size());assertTrue(decoded.getGenotype(0).isPhased());assertTrue(decoded.getGenotype(0).getAllele(1).isNoCall());
        assertTrue(decoded.getGenotype(1).getAllele(0).isNoCall());assertTrue(decoded.getGenotype(1).isPhased());
    }
    @Test public void invalidCoreCoordinatesSampleCountsAllelesAndTrailingFieldsAreRejected() throws Exception {
        var record=first("variants");
        for(int[] change:new int[][]{{0,-1},{0,100001},{4,-1},{8,0},{8,Integer.MAX_VALUE},{20,0}}) {
            byte[] bytes=record.shared().clone();ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(change[0],change[1]);
            assertThrows(IOException.class,()->BcfPreviewFrame.prepare(bytes,record.individual(),record.header().sourceSamples(),()->{}));
        }
        byte[] alleles=record.shared().clone();ByteBuffer.wrap(alleles).order(ByteOrder.LITTLE_ENDIAN).putShort(18,(short)4097);assertThrows(IOException.class,()->BcfPreviewFrame.prepare(alleles,record.individual(),2,()->{}));
        assertThrows(IOException.class,()->BcfPreviewFrame.prepare(java.util.Arrays.copyOf(record.shared(),record.shared().length+1),record.individual(),2,()->{}));
        assertThrows(IOException.class,()->BcfPreviewFrame.prepare(record.shared(),java.util.Arrays.copyOf(record.individual(),record.individual().length+1),2,()->{}));
    }
    @Test public void invalidPrimitiveExtendedLengthsTruncatedFieldsAndCancellationFail() throws Exception {
        var record=first("variants");
        for(byte[] descriptor:new byte[][]{{0x16},{(byte)0xf7,0x17},{(byte)0xf7,0x11,(byte)0xff},{0x21}}) {
            byte[] bytes=record.shared().clone();System.arraycopy(descriptor,0,bytes,24,descriptor.length);assertThrows(IOException.class,()->BcfPreviewFrame.prepare(bytes,record.individual(),2,()->{}));
        }
        assertThrows(IOException.class,()->BcfPreviewFrame.prepare(new byte[23],new byte[0],0,()->{}));
        assertThrows(IOException.class,()->BcfPreviewFrame.prepare(record.shared(),new byte[0],2,()->{}));
        assertThrows(CancellationException.class,()->BcfPreviewFrame.prepare(record.shared(),record.individual(),2,()->{throw new CancellationException();}));
    }
}
