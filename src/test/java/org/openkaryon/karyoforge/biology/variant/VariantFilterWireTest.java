package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import static org.junit.Assert.*;

public final class VariantFilterWireTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private VariantWire.Request request(boolean page) {
        UUID token=UUID.randomUUID();var cache=new VariantCache.Handle(Path.of(System.getProperty("java.io.tmpdir"),"variants-"+UUID.randomUUID()),token.toString());var context=new VariantWire.Context(UUID.randomUUID(),page?VariantWire.Operation.FILTER_PAGE:VariantWire.Operation.FILTER,token);
        return new VariantWire.Request(context,Path.of(System.getProperty("java.io.tmpdir"),"literal ;$() source.vcf"),cache,null,page?1:0,page?3:0,page?new int[]{2,0}:new int[0],page?null:"POS > 0",page?0:65536,page?new VariantSelection.Handle(token,UUID.randomUUID(),10,4,"POS > 0"):null);
    }
    private byte[] response(VariantWire.Request request,VariantWire.Reply reply) throws Exception {var output=new ByteArrayOutputStream();new VariantWire.Events(output,request.context()).reply(reply);return output.toByteArray();}
    private VariantWire.Reply read(byte[] bytes,VariantWire.Request request) throws Exception {return VariantWire.reply(new ByteArrayInputStream(bytes),request,(fraction,rows)->{});}
    private VariantRuntime.FilteredPage page(VariantWire.Request request) {return new VariantRuntime.FilteredPage(request.selection(),1,3,new int[]{2,0},List.of(new VariantRuntime.Row(2,List.of(new VariantRuntime.Cell("é🙂",true),new VariantRuntime.Cell(null,false)),null,false),new VariantRuntime.Row(9,List.of(new VariantRuntime.Cell("last",false),new VariantRuntime.Cell("x",false)),null,false)));}
    @Test public void filterAndSelectedPageRequestsRetainTheirNewFieldsAndRejectEveryTruncation() throws Exception {
        for(boolean page:List.of(false,true)) {
            var expected=request(page);var output=new ByteArrayOutputStream();VariantWire.request(output,expected);byte[] bytes=output.toByteArray();var actual=VariantWire.request(new ByteArrayInputStream(bytes));assertEquals(expected.expression(),actual.expression());assertEquals(expected.writeBudget(),actual.writeBudget());assertEquals(expected.selection(),actual.selection());assertEquals(expected.first(),actual.first());assertEquals(expected.rows(),actual.rows());assertArrayEquals(expected.columns(),actual.columns());
            for(int length=0;length<bytes.length;length++){byte[] truncated=Arrays.copyOf(bytes,length);assertThrows(IOException.class,()->VariantWire.request(new ByteArrayInputStream(truncated)));}assertThrows(IOException.class,()->VariantWire.request(new ByteArrayInputStream(Arrays.copyOf(bytes,bytes.length+1))));
        }
    }
    @Test public void selectionRepliesAreBoundToRequestIdCacheAndExactExpression() throws Exception {
        var request=request(false);var selected=new VariantSelection.Handle(request.context().cache(),request.context().request(),10,4,request.expression());assertEquals(selected,read(response(request,new VariantWire.Reply(null,null,selected,null)),request).selection());
        for(var wrong:List.of(new VariantSelection.Handle(UUID.randomUUID(),selected.id(),10,4,selected.expression()),new VariantSelection.Handle(selected.cache(),UUID.randomUUID(),10,4,selected.expression()),new VariantSelection.Handle(selected.cache(),selected.id(),10,4,"POS > 1")))assertThrows(IOException.class,()->read(response(request,new VariantWire.Reply(null,null,wrong,null)),request));
    }
    @Test public void sparseSelectedPagesKeepSourceIndexesAndRejectEveryTruncationOrMismatchedView() throws Exception {
        var request=request(true);var page=page(request);byte[] bytes=response(request,new VariantWire.Reply(null,null,null,page));var actual=read(bytes,request).filteredPage();assertEquals(page.rows(),actual.rows());assertEquals(page.selection(),actual.selection());assertEquals(3,actual.next());assertArrayEquals(page.columns(),actual.columns());
        for(int length=0;length<bytes.length;length++){byte[] truncated=Arrays.copyOf(bytes,length);assertThrows(IOException.class,()->read(truncated,request));}assertThrows(IOException.class,()->read(Arrays.copyOf(bytes,bytes.length+1),request));
        var wrong=new VariantRuntime.FilteredPage(page.selection(),0,2,page.columns(),page.rows());assertThrows(IOException.class,()->read(response(request,new VariantWire.Reply(null,null,null,wrong)),request));
        assertThrows(IllegalArgumentException.class,()->new VariantRuntime.FilteredPage(page.selection(),1,3,page.columns(),List.of(page.rows().getLast(),page.rows().getFirst())));
        assertThrows(IllegalArgumentException.class,()->new VariantRuntime.FilteredPage(page.selection(),1,3,new int[]{0,0},page.rows()));
    }
    @Test public void syntaxDiagnosticsRetainExactOffsetsAndRejectInvalidPositionsWrongOperationsAndTrailingData() throws Exception {
        var request=request(false);var output=new ByteArrayOutputStream();new VariantWire.Events(output,request.context()).syntax("unknown column",3);byte[] bytes=output.toByteArray();var error=assertThrows(VariantWire.SyntaxFailure.class,()->read(bytes,request));assertEquals(3,error.position());assertEquals("unknown column",error.getMessage());
        for(int position:new int[]{-2,8}){byte[] bad=bytes.clone();ByteBuffer.wrap(bad).putInt(bad.length-4,position);assertThrows(IOException.class,()->read(bad,request));}assertThrows(IOException.class,()->read(Arrays.copyOf(bytes,bytes.length+1),request));
        var selected=request(true);var other=new ByteArrayOutputStream();new VariantWire.Events(other,selected.context()).syntax("wrong operation",0);assertThrows(IOException.class,()->read(other.toByteArray(),selected));
    }
    @Test public void requestAndReplyShapeBoundsRejectInvalidFilterFieldsAndAmbiguousResults() {
        var request=request(false);assertThrows(IllegalArgumentException.class,()->new VariantWire.Request(request.context(),request.source(),request.handle(),null,0,0,new int[0],"x".repeat(65537),65536,null));assertThrows(IllegalArgumentException.class,()->new VariantWire.Request(request.context(),request.source(),request.handle(),null,0,0,new int[0],"bad\ud800",65536,null));assertThrows(IllegalArgumentException.class,()->new VariantWire.Request(request.context(),request.source(),request.handle(),null,0,0,new int[0],request.expression(),0,null));assertThrows(IllegalArgumentException.class,()->new VariantWire.Reply(null,null,null,null));
    }
    @Test public void requestVacancyAndReclaimPreservePriorResultsForeignEntriesAndTheOriginalSource() throws Exception {
        Path root=temp.newFolder().toPath();var cache=VariantCache.create(root);UUID current=UUID.randomUUID(),prior=UUID.randomUUID();Path currentMeta=cache.directory().resolve("filter-"+current+".meta"),currentBits=cache.directory().resolve("filter-"+current+".bits"),priorBits=cache.directory().resolve("filter-"+prior+".bits"),scratch=cache.directory().resolve("filter-"+UUID.randomUUID()+".tmp"),foreign=cache.directory().resolve("FOREIGN.tmp"),neighbor=root.resolve("source.vcf");Files.writeString(neighbor,"source unchanged");
        VariantSelection.prepareRequest(cache,current);for(Path path:List.of(currentMeta,currentBits,priorBits,scratch,foreign))Files.writeString(path,"retain unless owned request");assertThrows(IOException.class,()->VariantSelection.prepareRequest(cache,current));VariantSelection.reclaimRequest(cache,current,false);assertFalse(Files.exists(currentMeta));assertFalse(Files.exists(currentBits));assertFalse(Files.exists(scratch));assertTrue(Files.exists(priorBits));assertEquals("retain unless owned request",Files.readString(foreign));assertEquals("source unchanged",Files.readString(neighbor));
        Files.delete(foreign);try(var lease=VariantCache.acquire(cache)){lease.delete();}
    }
}
