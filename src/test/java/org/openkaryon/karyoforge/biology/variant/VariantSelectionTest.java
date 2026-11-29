package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantSelectionTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private Path source(int count) throws Exception {
        Path source=temp.newFile().toPath();try(var output=Files.newBufferedWriter(source)){output.write(VariantFilterTest.HEADER);for(int row=0;row<count;row++)output.write("chr1\t"+(row+1)+"\tid-"+row+"\tA\tC\t.\tPASS\tN="+(row%13)+";T="+(row%2==0?"even":"odd")+"\n");}return source;
    }
    private VariantStore open(Path source) throws Exception {return VariantStore.open(source,temp.newFolder().toPath(),VariantStoreTest.LIMITS,(fraction,rows)->{},()->{});}
    @Test public void retainedRankedPagesCrossEmptyAndPartialBlocksWithoutWholeResultArrays() throws Exception {
        try(var store=open(source(33001));var selection=VariantFilter.select("POS in (1,8192,24577,32768,33001)",store,1024*1024,()->{})) {
            assertArrayEquals(new int[]{0,8191,24576,32767,33000},selection.page(0,200,()->{}));assertArrayEquals(new int[]{8191,24576},selection.page(1,2,()->{}));assertArrayEquals(new int[]{33000},selection.page(4,200,()->{}));assertEquals(0,selection.page(5,200,()->{}).length);
            assertThrows(IllegalArgumentException.class,()->selection.page(0,201,()->{}));assertThrows(IllegalArgumentException.class,()->selection.page(6,1,()->{}));assertThrows(IllegalArgumentException.class,()->selection.page(-1,1,()->{}));
            var rows=new ArrayList<Integer>();selection.scan(rows::add,()->{});assertEquals(List.of(0,8191,24576,32767,33000),rows);
        }
    }
    @Test public void densePagesAndEmptySourcesRetainExactCountsAndValidPadding() throws Exception {
        for(int count:List.of(0,1,8192,8193))try(var store=open(source(count));var all=VariantFilter.select("",store,1024*1024,()->{});var none=VariantFilter.select("POS < 0",store,1024*1024,()->{})) {
            assertEquals(count,all.handle().matches());assertEquals(0,none.handle().matches());assertEquals(0,none.page(0,200,()->{}).length);
            int first=Math.max(0,count-200);int[] page=all.page(first,200,()->{});for(int i=0;i<page.length;i++)assertEquals(first+i,page[i]);
        }
    }
    @Test public void persistedSelectionReopensWithAFreshStoreAndRequiresItsOriginalCacheHandle() throws Exception {
        Path source=source(100);VariantCache.Handle cache;VariantSelection.Handle saved;
        try(var store=open(source)) {var selection=VariantFilter.select("N >= 10",store,65536,()->{});saved=selection.detach();cache=store.detach();}
        try(var store=VariantStore.reopen(source,cache,()->{});var selection=VariantSelection.reopen(store,saved,()->{})) {
            assertArrayEquals(new int[]{10,11,12,23,24,25},selection.page(0,6,()->{}));assertThrows(IOException.class,()->VariantSelection.reopen(store,new VariantSelection.Handle(UUID.randomUUID(),saved.id(),saved.rows(),saved.matches(),saved.expression()),()->{}));
            assertThrows(IOException.class,()->VariantSelection.reopen(store,new VariantSelection.Handle(saved.cache(),saved.id(),saved.rows(),saved.matches(),"N >= 11"),()->{}));
        }
    }
    @Test public void aSeparateSmallHeapJavaProcessReopensOnlyTheExplicitParentSelection() throws Exception {
        Path source=source(100);VariantCache.Handle cache;VariantSelection.Handle saved;
        try(var store=open(source)){var selection=VariantFilter.select("N >= 10",store,65536,()->{});saved=selection.detach();cache=store.detach();}
        String executable=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin",executable).toString(),"-Xmx32m","-cp",org.openkaryon.karyoforge.data.process.OwnedClasspath.build(VariantSelectionProbe.class,List.of(VariantSelection.class)),VariantSelectionProbe.class.getName(),source.toString(),cache.directory().toString(),cache.token(),saved.id().toString(),Integer.toString(saved.rows()),Integer.toString(saved.matches()),saved.expression());
        builder.environment().keySet().removeIf(name->List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH").contains(name.toUpperCase(java.util.Locale.ROOT)));var process=builder.start();
        try {assertTrue(process.waitFor(30,java.util.concurrent.TimeUnit.SECONDS));String errors=new String(process.getErrorStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);assertEquals(errors,0,process.exitValue());assertEquals("[10, 11, 12, 23, 24, 25]",new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).strip());}
        finally{if(process.isAlive())process.destroyForcibly();process.waitFor(5,java.util.concurrent.TimeUnit.SECONDS);}
        try(var store=VariantStore.reopen(source,cache,()->{});var selection=VariantSelection.reopen(store,saved,()->{})){assertEquals(saved,selection.handle());}
    }
    @Test public void modifiedMetadataAndTouchedBlocksFailEvenWithPreservedTimestamps() throws Exception {
        for(String suffix:List.of(".meta",".bits"))try(var store=open(source(100));var selection=VariantFilter.select("POS > 0",store,65536,()->{})) {
            Path path=store.operationFile("filter-"+selection.handle().id()+suffix);var time=Files.getLastModifiedTime(path);byte[] bytes=Files.readAllBytes(path);bytes[50]^=1;Files.write(path,bytes);Files.setLastModifiedTime(path,time);
            if(suffix.equals(".meta"))assertThrows(IOException.class,()->VariantSelection.reopen(store,selection.handle(),()->{}));else assertThrows(IOException.class,()->selection.page(0,1,()->{}));
        }
    }
    @Test public void completeScansValidateUnrequestedMiddleBlocksAndAllPrefixRanks() throws Exception {
        try(var store=open(source(50000));var selection=VariantFilter.select("POS > 0",store,65536,()->{})) {
            Path path=store.operationFile("filter-"+selection.handle().id()+".bits");var time=Files.getLastModifiedTime(path);
            try(var channel=FileChannel.open(path,StandardOpenOption.WRITE)){channel.write(ByteBuffer.wrap(new byte[]{99}),5L*VariantMasks.BLOCK+80);}
            Files.setLastModifiedTime(path,time);assertArrayEquals(new int[]{0},selection.page(0,1,()->{}));assertThrows(IOException.class,()->selection.scan(row->{},()->{}));
        }
    }
    @Test public void wrongRanksAndNonzeroSourcePaddingAreRejectedAfterAValidBlockChecksum() throws Exception {
        for(boolean padding:List.of(false,true))try(var store=open(source(9));var selection=VariantFilter.select("",store,65536,()->{})) {
            Path path=store.operationFile("filter-"+selection.handle().id()+".bits");var time=Files.getLastModifiedTime(path);byte[] bytes=Files.readAllBytes(path);
            if(padding)bytes[8+100]|=1;else ByteBuffer.wrap(bytes).putInt(4,1);
            byte[] checksum=VariantMasks.checksum(VariantMasks.context(store,()->{}),selection.handle().id(),bytes);System.arraycopy(checksum,0,bytes,8+VariantMasks.BYTES,32);Files.write(path,bytes);Files.setLastModifiedTime(path,time);
            assertThrows(IOException.class,()->VariantSelection.reopen(store,selection.handle(),()->{}));
        }
    }
    @Test public void sourceChangesClosedStoresAndCancelledReadsCannotPublishNewPages() throws Exception {
        Path source=source(50);try(var store=open(source);var selection=VariantFilter.select("",store,65536,()->{})) {
            var originalTime=Files.getLastModifiedTime(source);assertThrows(CancellationException.class,()->selection.page(0,1,()->{throw new CancellationException();}));Files.setLastModifiedTime(source,java.nio.file.attribute.FileTime.fromMillis(originalTime.toMillis()+5000));assertThrows(IOException.class,()->selection.page(0,1,()->{}));
            selection.close();assertTrue(VariantFilterTest.files(store).stream().noneMatch(name->name.startsWith("filter-")));
        }
    }
    @Test public void unexpectedNeighborsPreventCacheDeletionAndSelectionCleanupStaysFlat() throws Exception {
        var store=open(source(5));Path root=store.operationHandle().directory();var selection=VariantFilter.select("POS > 0",store,65536,()->{});selection.close();assertThrows(IOException.class,()->selection.page(0,1,()->{}));assertTrue(VariantFilterTest.files(store).stream().noneMatch(name->name.startsWith("filter-")));
        Path unknown=root.resolve("filter-not-a-uuid.bits");Files.writeString(unknown,"retain");assertThrows(IOException.class,store::close);assertEquals("retain",Files.readString(unknown));Files.delete(unknown);try(var lease=VariantCache.acquire(new VariantCache.Handle(root,Files.readAllLines(root.resolve(".owner")).get(1)))){lease.delete();}
    }
    @Test public void retainedSelectionLimitPreservesExistingResultsAndAllowsExplicitRelease() throws Exception {
        try(var store=open(source(1))) {
            var selections=new ArrayList<VariantSelection>();try {
                for(int index=0;index<64;index++)selections.add(VariantFilter.select("",store,65536,()->{}));
                assertTrue(assertThrows(IOException.class,()->VariantFilter.select("",store,65536,()->{})).getMessage().contains("at most 64"));assertArrayEquals(new int[]{0},selections.getFirst().page(0,200,()->{}));
                selections.removeLast().close();selections.add(VariantFilter.select("",store,65536,()->{}));
            }finally{for(var selection:selections)selection.close();}
        }
    }
    @Test public void transientForeignEntriesAreNeverDeletedAndCleanupWaitsBeforeRemovingOwnedFiles() throws Exception {
        var store=open(source(1));var cache=store.operationHandle();Path foreign=cache.directory().resolve("external.pending");Files.writeString(foreign,"external owner");
        var removed=new java.util.concurrent.CompletableFuture<Void>();var thread=Thread.ofVirtual().start(()->{
            try {Thread.sleep(150);assertEquals("external owner",Files.readString(foreign));assertTrue(Files.exists(cache.directory().resolve("schema")));assertTrue(Files.exists(cache.directory().resolve(".owner")));Files.delete(foreign);removed.complete(null);}
            catch(Throwable error){removed.completeExceptionally(error);}
        });
        try{store.close();removed.get(5,java.util.concurrent.TimeUnit.SECONDS);assertFalse(Files.exists(cache.directory()));}
        finally{thread.join(5000);if(Files.exists(foreign))Files.delete(foreign);}
    }
}
