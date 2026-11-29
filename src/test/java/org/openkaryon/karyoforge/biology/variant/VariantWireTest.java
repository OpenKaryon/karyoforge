package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantWireTest {
    private VariantWire.Request request(VariantWire.Operation operation) {
        var handle=new VariantCache.Handle(Path.of(System.getProperty("java.io.tmpdir"),"variants-"+UUID.randomUUID()),UUID.randomUUID().toString());
        boolean page=VariantWire.paging(operation),export=VariantWire.exporting(operation),tsv=operation==VariantWire.Operation.EXPORT_TSV,sort=operation==VariantWire.Operation.SORT;var selection=new VariantSelection.Handle(UUID.fromString(handle.token()),UUID.randomUUID(),2,2,"POS > 0");
        return new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(),operation,UUID.fromString(handle.token())),Path.of(System.getProperty("java.io.tmpdir"),"literal source ;$().vcf"),handle,operation==VariantWire.Operation.IMPORT?new VariantStore.Limits(1024*1024,1024,100,1024,1):null,0,page?2:0,page||tsv?new int[]{1,0}:new int[0],operation==VariantWire.Operation.FILTER?"POS > 1":null,operation==VariantWire.Operation.FILTER||sort||export?65536:0,VariantWire.filtered(operation)||sort||export?selection:null,sort?1:-1,sort,VariantWire.ordered(operation)?new VariantOrder.Handle(selection,UUID.randomUUID(),1,false):null,operation==VariantWire.Operation.DETAILS?new VariantDetails.Query(1,0):null);
    }
    private VariantRuntime.Summary summary() {return new VariantRuntime.Summary(2,false,30,null,false,List.of(new VariantRuntime.Column("CHROM",VariantSchema.Kind.TEXT,2,"source",false,false)));}
    private byte[] response(VariantWire.Request request) throws Exception {var output=new ByteArrayOutputStream();new VariantWire.Events(output,request.context()).reply(new VariantWire.Reply(summary(),null));return output.toByteArray();}
    @Test public void requestsRoundTripLiteralPathsLimitsAndExplicitPageColumns() throws Exception {
        for(var operation:VariantWire.Operation.values()) {
            var expected=request(operation);var output=new ByteArrayOutputStream();VariantWire.request(output,expected);var actual=VariantWire.request(new ByteArrayInputStream(output.toByteArray()));assertEquals(expected.context(),actual.context());assertEquals(expected.source(),actual.source());assertEquals(expected.handle(),actual.handle());assertEquals(expected.limits(),actual.limits());assertArrayEquals(expected.columns(),actual.columns());
        }
    }
    @Test public void progressAndSummaryStayBoundToTheExactRequestAndCache() throws Exception {
        var request=request(VariantWire.Operation.DESCRIBE);var output=new ByteArrayOutputStream();var events=new VariantWire.Events(output,request.context());events.progress(.5,1);events.reply(new VariantWire.Reply(summary(),null));var count=new AtomicInteger();var result=VariantWire.reply(new ByteArrayInputStream(output.toByteArray()),request,(fraction,rows)->{assertEquals(.5,fraction,0);assertEquals(1,rows);count.incrementAndGet();});assertEquals(summary(),result.summary());assertEquals(1,count.get());
        assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(output.toByteArray()),request(VariantWire.Operation.DESCRIBE),(fraction,rows)->{throw new AssertionError("Wrong-context progress was published");}));
    }
    @Test public void nullableCellsClippingAndPartialPagesRoundTripWithoutChangingSourcePositions() throws Exception {
        var request=request(VariantWire.Operation.PAGE);var page=new VariantRuntime.Page(2,0,1,new int[]{1,0},List.of(new VariantRuntime.Row(0,List.of(new VariantRuntime.Cell(null,false),new VariantRuntime.Cell("é🙂",true)),"chosen transcript",false)));
        var output=new ByteArrayOutputStream();new VariantWire.Events(output,request.context()).reply(new VariantWire.Reply(null,page));var result=VariantWire.reply(new ByteArrayInputStream(output.toByteArray()),request,(fraction,rows)->{}).page();assertEquals(1,result.next());assertEquals(page.rows(),result.rows());assertArrayEquals(page.columns(),result.columns());
    }
    @Test public void everyTruncatedSummaryAndTrailingOutputIsRejected() throws Exception {
        var request=request(VariantWire.Operation.DESCRIBE);byte[] bytes=response(request);
        for(int length=0;length<bytes.length;length++){byte[] truncated=java.util.Arrays.copyOf(bytes,length);assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(truncated),request,(fraction,rows)->{}));}
        byte[] extra=java.util.Arrays.copyOf(bytes,bytes.length+1);assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(extra),request,(fraction,rows)->{}));
    }
    @Test public void malformedFlagsVersionsCountsAndUtf8FailBeforeConstructingViews() throws Exception {
        var request=request(VariantWire.Operation.DESCRIBE);byte[] original=response(request);
        for(int offset:new int[]{0,4,21,38,39,40,44,63}){byte[] bytes=original.clone();bytes[offset]=(byte)255;assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(bytes),request,(fraction,rows)->{}));}
        var output=new ByteArrayOutputStream();var events=new VariantWire.Events(output,request.context());assertThrows(IOException.class,()->events.progress(Double.NaN,0));assertThrows(IllegalArgumentException.class,()->new VariantRuntime.Cell("bad\ud800",false));
    }
    @Test public void boundedResultsRejectDuplicateColumnsOutOfRangeRowsAndOversizedText() {
        assertThrows(IllegalArgumentException.class,()->new VariantRuntime.Cell("x".repeat(4097),false));assertThrows(IllegalArgumentException.class,()->new VariantRuntime.Cell(null,true));
        assertThrows(IllegalArgumentException.class,()->new VariantRuntime.Page(1,0,1,new int[]{0},List.of(new VariantRuntime.Row(1,List.of(new VariantRuntime.Cell("x",false)),null,false))));
        assertThrows(IllegalArgumentException.class,()->new VariantRuntime.Summary(2,false,0,null,false,List.of(new VariantRuntime.Column("A",VariantSchema.Kind.TEXT,1,"",false,false),new VariantRuntime.Column("a",VariantSchema.Kind.TEXT,1,"",false,false))));
    }
    @Test public void utf8PrefixesKeepCompleteCodePointsAndDeclareClipping() throws Exception {
        var result=VariantWire.prefix("é🙂Z",5);assertEquals("é",result.text());assertTrue(result.clipped());assertEquals("é🙂",VariantWire.prefix("é🙂Z",6).text());assertEquals("Z",VariantWire.prefix("Z",1).text());assertFalse(VariantWire.prefix("Z",1).clipped());
    }
    @Test public void workerProblemsAreBoundedAndDoNotPermitTrailingData() throws Exception {
        var request=request(VariantWire.Operation.IMPORT);var output=new ByteArrayOutputStream();new VariantWire.Events(output,request.context()).problem("source changed");assertEquals("source changed",assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(output.toByteArray()),request,(fraction,rows)->{})).getMessage());
        output.write(1);assertTrue(assertThrows(IOException.class,()->VariantWire.reply(new ByteArrayInputStream(output.toByteArray()),request,(fraction,rows)->{})).getMessage().contains("trailing"));
    }
}
