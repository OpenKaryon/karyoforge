package org.openkaryon.karyoforge.biology.variant;
import org.junit.Test;
import java.io.*;
import java.nio.file.Path;
import java.util.*;
import static org.junit.Assert.*;

public final class VariantExportWireTest {
    static VariantWire.Request request(VariantWire.Operation operation, boolean sorted, int[] columns) {
        UUID cache=UUID.randomUUID();var selected=new VariantSelection.Handle(cache,UUID.randomUUID(),300,205,"CHROM != '☃'");
        var handle=new VariantCache.Handle(Path.of(System.getProperty("java.io.tmpdir"),"variants-"+UUID.randomUUID()),cache.toString());
        return new VariantWire.Request(new VariantWire.Context(UUID.randomUUID(),operation,cache),Path.of(System.getProperty("java.io.tmpdir"),"literal ;$() source.vcf"),handle,null,0,0,columns,null,65536,selected,-1,false,sorted?new VariantOrder.Handle(selected,UUID.randomUUID(),1,false):null);
    }
    static byte[] encode(VariantWire.Request request)throws Exception {var bytes=new ByteArrayOutputStream();VariantWire.request(bytes,request);return bytes.toByteArray();}
    static VariantWire.Exported result(VariantWire.Request request) {return new VariantWire.Exported(request.selection(),request.order(),request.columns(),new VariantExport.Result(205,1234,"ab".repeat(32)));}
    static byte[] encode(VariantWire.Request request,VariantWire.Exported result)throws Exception {var bytes=new ByteArrayOutputStream();new VariantWire.Events(bytes,request.context()).reply(new VariantWire.Reply(null,null,null,null,null,null,result));return bytes.toByteArray();}
    static VariantWire.Reply decode(byte[] bytes,VariantWire.Request request)throws Exception {return VariantWire.reply(new ByteArrayInputStream(bytes),request,(a,b)->{});}
    @Test public void exportRequestsAndBoundResultsRoundTripAllFormatsAndCompleteColumnSets()throws Exception {
        for(var operation:List.of(VariantWire.Operation.EXPORT_VCF,VariantWire.Operation.EXPORT_BGZF,VariantWire.Operation.EXPORT_TSV)) {
            var expected=request(operation,operation==VariantWire.Operation.EXPORT_TSV,operation==VariantWire.Operation.EXPORT_TSV?java.util.stream.IntStream.range(0,4096).toArray():new int[0]);var actual=VariantWire.request(new ByteArrayInputStream(encode(expected)));
            assertEquals(expected.context(),actual.context());assertEquals(expected.selection(),actual.selection());assertEquals(expected.order(),actual.order());assertEquals(expected.writeBudget(),actual.writeBudget());assertArrayEquals(expected.columns(),actual.columns());
            var result=decode(encode(expected,result(expected)),expected).exported();assertEquals(expected.selection(),result.selection());assertEquals(expected.order(),result.order());assertArrayEquals(expected.columns(),result.columns());assertEquals(1234,result.result().bytes());
        }
        var source=request(VariantWire.Operation.EXPORT_TSV,false,new int[]{2,1});assertNull(VariantWire.request(new ByteArrayInputStream(encode(source))).order());
    }
    @Test public void invalidFormatFieldsCannotBecomeARequest()throws Exception {
        assertThrows(IllegalArgumentException.class,()->request(VariantWire.Operation.EXPORT_VCF,true,new int[0]));assertThrows(IllegalArgumentException.class,()->request(VariantWire.Operation.EXPORT_BGZF,false,new int[]{1}));
        assertThrows(IllegalArgumentException.class,()->request(VariantWire.Operation.EXPORT_TSV,false,new int[0]));assertThrows(IllegalArgumentException.class,()->request(VariantWire.Operation.EXPORT_TSV,false,new int[]{1,1}));
    }
    @Test public void everyTruncationTrailingByteAndInvalidOptionalOrderFlagAreRejected()throws Exception {
        var request=request(VariantWire.Operation.EXPORT_TSV,false,new int[]{2,1});byte[] encoded=encode(request);
        for(int cut=0;cut<encoded.length;cut++) {byte[] part=Arrays.copyOf(encoded,cut);assertThrows(IOException.class,()->VariantWire.request(new ByteArrayInputStream(part)));}
        byte[] trailing=Arrays.copyOf(encoded,encoded.length+1);assertThrows(IOException.class,()->VariantWire.request(new ByteArrayInputStream(trailing)));encoded[encoded.length-1]=2;assertThrows(IOException.class,()->VariantWire.request(new ByteArrayInputStream(encoded)));
        byte[] response=encode(request,result(request));for(int cut=0;cut<response.length;cut++){byte[] part=Arrays.copyOf(response,cut);assertThrows(IOException.class,()->decode(part,request));}
        assertThrows(IOException.class,()->decode(Arrays.copyOf(response,response.length+1),request));response[response.length-1]='g';assertThrows(IOException.class,()->decode(response,request));
    }
    @Test public void mismatchedSelectionOrderColumnRowsBudgetAndContextAreRejected()throws Exception {
        var request=request(VariantWire.Operation.EXPORT_TSV,true,new int[]{2,1});var result=result(request);
        var wrongSelection=new VariantSelection.Handle(request.context().cache(),UUID.randomUUID(),300,205,request.selection().expression());
        assertThrows(IOException.class,()->decode(encode(request,new VariantWire.Exported(wrongSelection,null,new int[]{2,1},result.result())),request));
        assertThrows(IOException.class,()->decode(encode(request,new VariantWire.Exported(request.selection(),null,new int[]{2,1},result.result())),request));
        assertThrows(IOException.class,()->decode(encode(request,new VariantWire.Exported(request.selection(),request.order(),new int[]{1,2},result.result())),request));
        assertThrows(IOException.class,()->decode(encode(request,new VariantWire.Exported(request.selection(),request.order(),new int[]{2,1},new VariantExport.Result(205,65537,"00".repeat(32)))),request));
        byte[] wrongRows=encode(request,result);java.nio.ByteBuffer.wrap(wrongRows).putInt(wrongRows.length-80,204);assertThrows(IOException.class,()->decode(wrongRows,request));
        assertThrows(IOException.class,()->decode(encode(request,result),request(VariantWire.Operation.EXPORT_TSV,true,new int[]{2,1})));
    }
    @Test public void exportReplyCannotBeAcceptedAsAPageOrAnImport()throws Exception {
        var request=request(VariantWire.Operation.EXPORT_VCF,false,new int[0]);byte[] bytes=encode(request,result(request));bytes[39]=1;assertThrows(IOException.class,()->decode(bytes,request));
        assertThrows(IllegalArgumentException.class,()->new VariantWire.Reply(null,null,null,null,null,null,null));
    }
}
