package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantOrderTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    static final long BUDGET = 256L * 1024 * 1024;
    VariantStore store(String body, boolean fallback) throws Exception {
        var source = temp.newFile().toPath();Files.writeString(source, VariantFilterTest.HEADER + body);return VariantStore.open(source, temp.newFolder().toPath(), new VariantStore.Limits(BUDGET, fallback ? 1 : 65536, 100000, 65536, 2), (fraction, rows) -> {}, () -> {});
    }
    static String row(int position, String number, String text) {return "chr1\t"+position+"\t.\tA\tG\t.\tPASS\tN="+number+";T="+text+"\n";}
    static int[] all(VariantOrder order) throws Exception {var rows = new ArrayList<Integer>();order.scan(rows::add, () -> {});return rows.stream().mapToInt(Integer::intValue).toArray();}
    static Set<String> files(VariantStore store) throws Exception {try (var paths = Files.list(store.operationHandle().directory())) {var result = new TreeSet<String>();paths.forEach(path -> result.add(path.getFileName().toString()));return result;}}
    static VariantOrder sorted(VariantStore store, VariantSelection selection, String column, boolean ascending, int chunk) throws Exception {return VariantOrder.sort(store, new VariantOrder.Handle(selection.handle(), UUID.randomUUID(), store.schema().indexOf(column), ascending), BUDGET, chunk, () -> {});}
    @Test public void numericMissingValuesStayLastInBothDirectionsWithStableSourceTiesAndASelectionSubset() throws Exception {
        String source = row(1,"2","b")+row(2,".","a")+row(3,"-1","d")+row(4,"2","c")+row(5,"Infinity","e")+row(6,"NaN","f")+row(7,"-0.0","g")+row(8,"0.0","h");
        try (var store = store(source,false);var selection = VariantFilter.select("POS != 3",store,BUDGET,()->{})) {
            var before = files(store);
            try (var up = sorted(store,selection,"N",true,2);var down = sorted(store,selection,"N",false,2)) {assertArrayEquals(new int[]{6,7,0,3,4,1,5},all(up));assertArrayEquals(new int[]{4,0,3,7,6,1,5},all(down));assertArrayEquals(new int[]{0,1,3,4,5,6,7},selection.page(0,200,()->{}));}
            assertEquals(before, files(store));
        }
    }
    @Test public void dictionaryAndFallbackSortCompleteTextKeysIdenticallyWithCaseInsensitiveStableTies() throws Exception {
        String source = row(1,"1","beta")+row(2,"1","ALPHA")+row(3,"1","Beta")+row(4,"1",".")+row(5,"1","alpha")+row(6,"1","zeta")+row(7,"1","Alpha");
        for (boolean fallback : List.of(false,true)) try (var store = store(source,fallback);var selection = VariantFilter.select("",store,BUDGET,()->{})) {
            assertEquals(!fallback,store.indexed(store.schema().indexOf("T")));
            try (var up = sorted(store,selection,"T",true,2);var down = sorted(store,selection,"T",false,2)) {assertArrayEquals(new int[]{1,4,6,0,2,5,3},all(up));assertArrayEquals(new int[]{5,0,2,1,4,6,3},all(down));}
        }
    }
    @Test public void unicodeComparisonMatchesTheJdkIncludingSupplementaryCasePairsAndPrefixes() throws Exception {
        var values = new ArrayList<>(List.of("I","ı","İ","i","Σ","ς","σ","K","K","k","😀","😀a","𐐀","𐐨","𐐀a","𐐨B","Å","å","ß","ẞ","á","Á","α","z","𐓀","𐓨"));
        var random = new Random(8192);for (int at = 0; at < 120; at++) {StringBuilder value = new StringBuilder();for (int part = 0; part < 3; part++) value.appendCodePoint(new int[]{'a','B',0x130,0x3c2,0x212a,0x10400,0x10428,0x1f600,0x00df}[random.nextInt(9)]);values.add(value.toString());}
        StringBuilder source = new StringBuilder();for (int index = 0; index < values.size(); index++) source.append(row(index+1,"1",values.get(index)));
        for (boolean fallback : List.of(false,true)) try (var store = store(source.toString(),fallback);var selection = VariantFilter.select("",store,BUDGET,()->{})) {
            for (boolean ascending : List.of(true,false)) {var expected = new ArrayList<Integer>();for (int index = 0; index < values.size(); index++) expected.add(index);expected.sort((a,b)->{int result=String.CASE_INSENSITIVE_ORDER.compare(values.get(a),values.get(b));return result==0?Integer.compare(a,b):ascending?result:-result;});try (var order=sorted(store,selection,"T",ascending,7)) {assertArrayEquals(expected.stream().mapToInt(Integer::intValue).toArray(),all(order));}}
        }
    }
    @Test public void mergeLevelsAndCrossBlockPagesCoverTheCompleteResultWithoutChangingTheFilter() throws Exception {
        int count=4300;StringBuilder source=new StringBuilder();for(int row=0;row<count;row++)source.append(row(row+1,Integer.toString((count-row)%19),"v"+row));
        try(var store=store(source.toString(),true);var selection=VariantFilter.select("POS > 3",store,BUDGET,()->{});var order=sorted(store,selection,"N",true,8)) {
            var expected=new ArrayList<Integer>();for(int row=3;row<count;row++)expected.add(row);expected.sort(Comparator.<Integer>comparingInt(row->(count-row)%19).thenComparingInt(Integer::intValue));int[] all=expected.stream().mapToInt(Integer::intValue).toArray();assertArrayEquals(all,all(order));assertArrayEquals(Arrays.copyOfRange(all,4080,4280),order.page(4080,200,()->{}));assertArrayEquals(new int[0],order.page(all.length,200,()->{}));assertEquals(4297,selection.handle().matches());
            assertTrue(files(store).stream().noneMatch(name->name.startsWith("sort-")));assertThrows(IllegalArgumentException.class,()->order.page(0,201,()->{}));assertThrows(IllegalArgumentException.class,()->order.page(-1,1,()->{}));
        }
    }
    @Test public void longCommonPrefixesAreComparedFromDiskBeyondDisplayClippingAndKeyBlockBoundaries() throws Exception {
        String prefix="x".repeat(180000)+"𐐀";String source=row(1,"1",prefix+"Z")+row(2,"1",prefix+"a")+row(3,"1",prefix+"A")+row(4,"1",prefix+"B");
        try(var store=store(source,true);var selection=VariantFilter.select("",store,BUDGET,()->{});var order=sorted(store,selection,"T",true,2)) {assertArrayEquals(new int[]{1,2,3,0},all(order));}
    }
    @Test public void emptyAndSingletonSelectionsHaveValidDetachedAndReopenedOrders() throws Exception {
        try(var store=store(row(1,"1","a"),false);var empty=VariantFilter.select("POS < 0",store,BUDGET,()->{});var one=VariantFilter.select("",store,BUDGET,()->{})) {
            for(var selection:List.of(empty,one)) {var order=sorted(store,selection,"T",false,2);var handle=order.detach();assertThrows(IOException.class,()->order.page(0,1,()->{}));try(var reopened=VariantOrder.reopen(store,handle,()->{})) {assertEquals(selection.handle().matches(),all(reopened).length);}}
        }
    }
    @Test public void invalidForeignAndCollidingHandlesNeverReplacePreviouslyRetainedResults() throws Exception {
        try(var store=store(row(1,"1","a"),false);var other=store(row(1,"1","b"),false);var selection=VariantFilter.select("",store,BUDGET,()->{});var foreign=VariantFilter.select("",other,BUDGET,()->{});var order=sorted(store,selection,"T",true,2)) {
            var before=files(store);assertThrows(IOException.class,()->VariantOrder.sort(store,foreign.handle(),0,true,BUDGET,()->{}));assertThrows(IOException.class,()->VariantOrder.reopen(other,order.handle(),()->{}));assertThrows(IOException.class,()->VariantOrder.sort(store,order.handle(),BUDGET,2,()->{}));assertThrows(IOException.class,()->VariantOrder.reopen(store,new VariantOrder.Handle(selection.handle(),order.handle().id(),order.handle().column(),false),()->{}));assertThrows(IllegalArgumentException.class,()->VariantOrder.sort(store,order.handle(),BUDGET,1,()->{}));assertEquals(before,files(store));assertArrayEquals(new int[]{0},all(order));
        }
    }
    @Test public void cancellationAtSeveralSortPhasesAndDiskBudgetFailuresReclaimOnlyNewFiles() throws Exception {
        StringBuilder source=new StringBuilder();for(int row=0;row<1500;row++)source.append(row(row+1,Integer.toString(1500-row),"text"+row));
        try(var store=store(source.toString(),false);var selection=VariantFilter.select("",store,BUDGET,()->{});var retained=sorted(store,selection,"N",true,8)) {
            var before=files(store);for(int limit:List.of(1,30,100,900,3000)) {var calls=new AtomicInteger();assertThrows(CancellationException.class,()->VariantOrder.sort(store,new VariantOrder.Handle(selection.handle(),UUID.randomUUID(),store.schema().indexOf("T"),true),BUDGET,8,()->{if(calls.incrementAndGet()==limit)throw new CancellationException();}));assertEquals(before,files(store));}
            for(long budget:List.of(1L,500L,30000L)) {assertThrows(IOException.class,()->VariantOrder.sort(store,selection.handle(),store.schema().indexOf("N"),true,budget,()->{}));assertEquals(before,files(store));}assertEquals(1500,all(retained).length);
        }
    }
    @Test public void retainedMetadataAndMiddleRowChecksumsRejectCorruptionAndKeepSelectionUsable() throws Exception {
        StringBuilder source=new StringBuilder();for(int row=0;row<9000;row++)source.append(row(row+1,Integer.toString(row),"a"));
        try(var store=store(source.toString(),false);var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            var order=sorted(store,selection,"N",true,100);var handle=order.detach();Path data=VariantOrder.path(store,handle.id(),".rows");var stamp=Files.getLastModifiedTime(data);byte[] bytes=Files.readAllBytes(data);bytes[VariantOrder.BLOCK+12]^=1;Files.write(data,bytes);Files.setLastModifiedTime(data,stamp);
            try(var reopened=VariantOrder.reopen(store,handle,()->{})) {assertThrows(IOException.class,()->reopened.page(4096,1,()->{}));assertThrows(IOException.class,()->reopened.scan(row->{},()->{}));}assertEquals(9000,selection.handle().matches());assertEquals(200,selection.page(0,200,()->{}).length);
        }
    }
    @Test public void parentReleaseAndSourceChangeInvalidateReadsButStillAllowExactOrderCleanup() throws Exception {
        try(var store=store(row(1,"1","a"),false)) {var selection=VariantFilter.select("",store,BUDGET,()->{});var order=sorted(store,selection,"N",true,2);selection.close();assertThrows(IOException.class,()->order.page(0,1,()->{}));order.close();assertTrue(files(store).stream().noneMatch(name->name.startsWith("order-")));}
        var source=temp.newFile().toPath();Files.writeString(source,VariantFilterTest.HEADER+row(1,"1","a"));try(var store=VariantStore.open(source,temp.newFolder().toPath(),(a,b)->{},()->{});var selection=VariantFilter.select("",store,BUDGET,()->{})) {var order=sorted(store,selection,"N",true,2);Files.delete(source);assertThrows(IOException.class,()->order.page(0,1,()->{}));order.close();assertTrue(files(store).stream().noneMatch(name->name.startsWith("order-")));}
    }
    @Test public void corruptedScratchRunIsRejectedEvenWhenItsLengthAndTimestampArePreserved() throws Exception {
        StringBuilder source=new StringBuilder();for(int row=0;row<40;row++)source.append(row(row+1,Integer.toString(row),"text"+row));
        try(var store=store(source.toString(),false);var selection=VariantFilter.select("",store,BUDGET,()->{})) {
            var before=files(store);var changed=new java.util.concurrent.atomic.AtomicBoolean();
            assertThrows(IOException.class,()->VariantOrder.sort(store,new VariantOrder.Handle(selection.handle(),UUID.randomUUID(),store.schema().indexOf("N"),true),BUDGET,8,()->{
                if(changed.get())return;try(var paths=Files.list(store.operationHandle().directory())) {for(Path path:paths.filter(p->p.getFileName().toString().startsWith("sort-")).toList()) {if(Files.size(path)!=72+24*40)continue;var stamp=Files.getLastModifiedTime(path);byte[] bytes=Files.readAllBytes(path);bytes[44]^=1;Files.write(path,bytes);Files.setLastModifiedTime(path,stamp);changed.set(true);break;}}catch(IOException error){throw new java.io.UncheckedIOException(error);}
            }));assertTrue(changed.get());assertEquals(before,files(store));assertEquals(40,selection.page(0,200,()->{}).length);
        }
    }
    @Test public void requestCleanupIsScopedToItsExactIdentityAndRecognizedScratchNames() throws Exception {
        VariantCache.Handle cache;VariantSelection.Handle selectionHandle;VariantOrder.Handle orderHandle;
        try(var store=store(row(1,"1","a"),false)) {var selected=VariantFilter.select("",store,BUDGET,()->{});var order=sorted(store,selected,"N",true,2);selectionHandle=selected.detach();orderHandle=order.detach();cache=store.detach();}
        UUID request=UUID.randomUUID();VariantOrder.prepareRequest(cache,request);Path scratch=cache.directory().resolve("sort-"+request+"-"+UUID.randomUUID()+".tmp"),neighbor=cache.directory().resolve("sort-"+UUID.randomUUID()+"-"+UUID.randomUUID()+".tmp"),unknown=cache.directory().resolve("sort-"+request+"-FOREIGN.tmp");Files.writeString(scratch,"owned request");Files.writeString(neighbor,"other request");Files.writeString(unknown,"foreign");
        try {assertThrows(IOException.class,()->VariantOrder.prepareRequest(cache,request));VariantOrder.reclaimRequest(cache,request,false);assertFalse(Files.exists(scratch));assertTrue(Files.exists(neighbor));assertTrue(Files.exists(unknown));assertThrows(IOException.class,()->VariantOrder.prepareRequest(cache,request));assertTrue(Files.exists(cache.directory().resolve("order-"+orderHandle.id()+".rows")));assertTrue(Files.exists(cache.directory().resolve("filter-"+selectionHandle.id()+".bits")));assertThrows(IOException.class,()->VariantOrder.prepareRequest(cache,orderHandle.id()));}
        finally {Files.deleteIfExists(unknown);try(var lease=VariantCache.acquire(cache)){lease.delete();}}
    }
}
