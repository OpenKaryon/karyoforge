package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.file.Path;
import java.util.List;
import static org.junit.Assert.*;

public final class GenomeWireTest {
    @Rule public TemporaryFolder files = new TemporaryFolder();
    private static GenomeResult result() {
        return new GenomeResult(new GenomeRegion("chr1", 1, 4), "FASTA indexed subsequence lookup",
                List.of(new GenomeResult.Item("reference", "chr1", 1, 4, false, "ACGT")), List.of("owned metadata λ"), false, 4, 18);
    }
    private static byte[] encoded(GenomeResult result) throws IOException {
        var bytes = new ByteArrayOutputStream(); GenomeWire.write(bytes, result); return bytes.toByteArray();
    }
    @Test public void boundedResultRoundtripPreservesEveryField() throws Exception {
        assertEquals(result(), GenomeWire.read(new ByteArrayInputStream(encoded(result()))));
    }
    @Test public void untrustedLengthsFlagsAndHugeCountsFailBeforeTheirPayloadIsRead() throws Exception {
        for (int mode=0;mode<4;mode++) {
            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);out.writeInt(0x4b464731);out.writeByte(mode==0?3:1);
            if(mode==1)out.writeInt(Integer.MAX_VALUE);
            if(mode==2){out.writeInt(1);out.writeByte(0xff);}
            if(mode==3){out.writeInt(4);out.writeBytes("chr1");out.writeInt(1);out.writeInt(4);out.writeInt(1);out.writeByte('x');out.writeInt(Integer.MAX_VALUE);}
            assertThrows(IOException.class,()->GenomeWire.read(new ByteArrayInputStream(bytes.toByteArray())));
        }
    }
    @Test public void truncatedAndTrailingResponseBytesAreRejected() throws Exception {
        byte[] data=encoded(result());
        assertThrows(IOException.class,()->GenomeWire.read(new ByteArrayInputStream(java.util.Arrays.copyOf(data,data.length-1))));
        byte[] extra=java.util.Arrays.copyOf(data,data.length+1);extra[extra.length-1]=1;
        assertThrows(IOException.class,()->GenomeWire.read(new ByteArrayInputStream(extra)));
    }
    @Test public void decoderErrorsRemainBoundedCompleteUtf8Text() throws Exception {
        var bytes=new ByteArrayOutputStream();GenomeWire.error(bytes,"λ".repeat(10000));
        var failure=assertThrows(IOException.class,()->GenomeWire.read(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals("λ".repeat(2048),failure.getMessage());
    }
    @Test public void maximumRecordCountStreamsThroughABoundedPipe() throws Exception {
        var item=new GenomeResult.Item("alignment","owned",1,4,false,"A".repeat(4096));
        var expected=new GenomeResult(new GenomeRegion("chr1",1,4),"owned index",java.util.Collections.nCopies(2000,item),List.of(),true,123,45);
        try(var input=new PipedInputStream(64*1024)){
            var output=new PipedOutputStream(input);
            var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
            var writer=Thread.ofVirtual().start(()->{try(output){GenomeWire.write(output,expected);}catch(Throwable error){failure.set(error);}});
            var actual=GenomeWire.read(input);writer.join(10000);
            assertFalse(writer.isAlive());assertNull(failure.get());assertEquals(expected,actual);
        }
    }
    @Test public void malformedResultTextAndCoordinatesDoNotReachSwing() {
        assertThrows(IllegalArgumentException.class,()->new GenomeResult.Item("reference","x",0,4,false,"ACGT"));
        assertThrows(IllegalArgumentException.class,()->new GenomeResult.Item("reference","x",1,4,false,"x".repeat(4097)));
        assertThrows(IllegalArgumentException.class,()->new GenomeRegion("bad\ud800",1,4));
    }
    @Test public void classpathResolutionNeverOpensAnIdeJarConnection() throws Exception {
        Path jar=files.newFile("owned #cache.jar").toPath().toAbsolutePath();String name=GenomeWorker.class.getName().replace('.','/')+".class";
        URL resource=new URL(null,"jar:"+jar.toUri()+"!/"+name,new URLStreamHandler(){@Override protected URLConnection openConnection(URL url){throw new AssertionError("No resource connection is needed");}});
        assertEquals(jar,GenomeClasspath.resourceLocation(resource,name));
        assertTrue(GenomeClasspath.build(GenomeWorker.class,List.of()).contains(GenomeClasspath.location(GenomeWorker.class).toString()));
    }
    @Test public void mismatchedNestedAndRemoteJarResourcesAreRejected() throws Exception {
        Path jar=files.newFile("owned.jar").toPath().toAbsolutePath();String name="org/openkaryon/owned/Worker.class";
        for(String uri:List.of("jar:"+jar.toUri()+"!/wrong.class","jar:"+jar.toUri()+"!/nested.jar!/"+name,"jar:https://example.invalid/worker.jar!/"+name,"jar:"+jar.toUri()+"!/"+name+"#fragment")){
            var resource=new URL(null,uri,new URLStreamHandler(){@Override protected URLConnection openConnection(URL url){throw new AssertionError();}});
            assertThrows(IOException.class,()->GenomeClasspath.resourceLocation(resource,name));
        }
    }
}
