package org.openkaryon.karyoforge.biology.genome;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import static org.junit.Assert.*;

public final class BcfLocusReaderTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private Path fixture(String name,boolean alias) throws Exception {return BcfTestData.fixture(temp.newFolder().toPath(),name,alias);}
    private GenomeResult query(Path source,String locus) throws Exception {return GenomeProcess.query(source,GenomeRegion.parse(locus),()->{});}
    private static Map<String,String> fields(String row,int column,String separator) {
        var result=new java.util.LinkedHashMap<String,String>();
        for(String item:row.split("\t",-1)[column].split(separator)) {int equal=item.indexOf('=');result.put(equal<0?item:item.substring(0,equal),equal<0?"":item.substring(equal+1));}return result;
    }
    private static Map<String,String> genotype(String row,int sample) {
        String[] columns=row.split("\t",-1),keys=columns[8].split(":"),values=columns[9+sample].split(":",-1);var result=new java.util.LinkedHashMap<String,String>();
        for(int index=0;index<keys.length;index++)result.put(keys[index],index<values.length?values[index]:".");return result;
    }
    @Test public void officialBcftoolsRecordsRetainMissingValuesPhasePloidyAndDictionaryAliases() throws Exception {
        for(boolean alias:List.of(false,true)) {
            Path source=fixture("variants",alias);byte[] before=Files.readAllBytes(source);var result=query(source,"chr1:195-210");
            assertEquals(List.of("target-snp","multi"),result.items().stream().map(GenomeResult.Item::name).toList());
            assertEquals("BCF 2.2 CSI indexed chunk query",result.access());assertFalse(result.limited());
            String row=result.items().getLast().detail();assertEquals("1/2",genotype(row,0).get("GT"));assertEquals("1",genotype(row,1).get("GT"));
            assertEquals(".,5,.",genotype(row,1).get("AD"));assertEquals("9,.,1",genotype(row,1).get("PL"));
            assertEquals("literal%3Bvalue",fields(result.items().getFirst().detail(),7,";").get("NOTE"));
            String phased=query(source,"chr1:211-214").items().getFirst().detail();assertEquals("0|.",genotype(phased,0).get("GT"));assertEquals(".|1",genotype(phased,1).get("GT"));
            var deletion=query(source,"chr1:220-221").items().getFirst();assertEquals(215,deletion.start());assertEquals(230,deletion.end());
            assertArrayEquals(before,Files.readAllBytes(source));assertEquals(0,GenomeProcess.activeChildren());
        }
        String collision=query(fixture("aliases",false),"chr1:500-500").items().getFirst().detail();
        assertEquals("KF_PREVIEW_AD",collision.split("\t")[2]);assertEquals("AD",collision.split("\t")[6]);
        assertEquals(Map.of("AD",".,5","NOTE","KF_PREVIEW_AD","KF_PREVIEW_AD","literal"),fields(collision,7,";"));
        assertEquals("1,.",genotype(collision,0).get("AD"));assertEquals("9,.,1",genotype(collision,0).get("PL"));assertEquals("7",genotype(collision,0).get("KF_PREVIEW_AD"));
    }
    @Test public void sparseDictionariesCohortPrefixesAndDistantQueriesUseActualIndexChunks() throws Exception {
        Path sparse=fixture("sparse",false);assertEquals("sparse-first",query(sparse,"chr1:600-600").items().getFirst().name());assertEquals("sparse-second",query(sparse,"chr2:10-10").items().getFirst().name());
        var cohort=query(fixture("cohort",false),"chr1:300-300");assertEquals(41,cohort.items().getFirst().detail().split("\t",-1).length);assertTrue(cohort.notes().get(1).contains("Samples: 40"));
        Path distant=fixture("distant",false);var result=query(distant,"chr1:800000-800100");assertEquals("far-variant",result.items().getFirst().name());assertTrue(result.dataBytes()<Files.size(distant)/2);assertTrue(result.indexBytes()>0);
        assertTrue(query(distant,"chr1:900000-900010").items().isEmpty());assertThrows(IOException.class,()->query(distant,"absent:1-10"));
    }
    @Test public void additionalOverlapSetsRecordLimitAndLongValuePreviewsHaveCompleteUtf8Prefixes() throws Exception {
        var dense=query(fixture("dense",false),"chr1:95-105");assertEquals(2000,dense.items().size());assertTrue(dense.limited());
        for(String name:List.of("long-info","long-format")) {
            var result=query(fixture(name,false),name.equals("long-info")?"chr1:400-400":"chr1:410-410");var item=result.items().getFirst();
            assertTrue(item.name().getBytes(StandardCharsets.UTF_8).length<=256);assertTrue(item.detail().getBytes(StandardCharsets.UTF_8).length<=4096);assertFalse(item.detail().contains("�"));
            assertTrue(result.notes().getLast().contains("shortened before decoding"));assertFalse(result.limited());
        }
    }
    @Test public void missingStaleOversizedAndMalformedPreferredIndexesNeverFallBackOrGenerate() throws Exception {
        Path source=fixture("variants",true),preferred=Path.of(source+".csi");Files.write(preferred,BcfTestData.resource("variants.bcf.csi"));
        Files.setLastModifiedTime(preferred,FileTime.fromMillis(Files.getLastModifiedTime(source).toMillis()-5000));assertTrue(assertThrows(IOException.class,()->query(source,"chr1:200-200")).getMessage().contains("older"));
        try(var data=new java.io.RandomAccessFile(preferred.toFile(),"rw")){data.setLength(TabixChunks.MAX_INDEX_BYTES+1);}Files.setLastModifiedTime(preferred,Files.getLastModifiedTime(source));
        assertTrue(assertThrows(IOException.class,()->query(source,"chr1:200-200")).getMessage().contains("64 MiB"));
        Files.write(preferred,new byte[]{1,2,3});Files.setLastModifiedTime(preferred,Files.getLastModifiedTime(source));assertThrows(IOException.class,()->query(source,"chr1:200-200"));
        Files.delete(preferred);Files.delete(source.resolveSibling("owned source.csi"));assertTrue(assertThrows(IOException.class,()->query(source,"chr1:200-200")).getMessage().contains("existing .csi"));assertFalse(Files.exists(preferred));
    }
    @Test public void bgzfCrcAndSizeCorruptionFailWithinTheOwnedWorker() throws Exception {
        for(int footer:new int[]{8,4}) {
            Path source=fixture("variants",false);byte[] bytes=Files.readAllBytes(source);int block=(bytes[16]&255)+((bytes[17]&255)<<8)+1;bytes[block-footer]^=1;Files.write(source,bytes);
            Files.setLastModifiedTime(Path.of(source+".csi"),Files.getLastModifiedTime(source));assertThrows(IOException.class,()->query(source,"chr1:200-200"));assertEquals(0,GenomeProcess.activeChildren());
        }
    }
    private Path synthetic(byte[] header,byte[] record,int repeats) throws Exception {
        Path source=temp.newFolder().toPath().resolve("bounded.bcf");byte[] first=BgzfFastaLocusReaderTest.block(header),block=BgzfFastaLocusReaderTest.block(record);
        try(var out=Files.newOutputStream(source)){out.write(first);for(int index=0;index<repeats;index++)out.write(block);}
        var csi=new TabixChunksTest.Index();csi.write(new byte[]{'C','S','I',1});csi.i(14).i(5).i(0).i(1).i(1);TabixChunksTest.bin(csi,true,0,(long)first.length<<16,Files.size(source)<<16);
        Files.write(Path.of(source+".csi"),csi.value());Files.setLastModifiedTime(Path.of(source+".csi"),Files.getLastModifiedTime(source));return source;
    }
    @Test public void exactlyTwoThousandOverlapsAreCompleteAndAnAdditionalOneAloneMarksTruncation() throws Exception {
        byte[] decoded;try(var input=new GZIPInputStream(new ByteArrayInputStream(BcfTestData.resource("variants.bcf")))){decoded=input.readAllBytes();}
        var sizes=ByteBuffer.wrap(decoded).order(ByteOrder.LITTLE_ENDIAN);int boundary=9+sizes.getInt(5),length=8+sizes.getInt(boundary)+sizes.getInt(boundary+4);
        byte[] header=Arrays.copyOf(decoded,boundary),record=Arrays.copyOfRange(decoded,boundary,boundary+length);
        for(int count:List.of(2000,2001)){var result=query(synthetic(header,record,count),"chr1:200-200");assertEquals(2000,result.items().size());assertEquals(count==2001,result.limited());}
    }
    @Test public void oversizedRecordLengthsAndSelectedDecodeExpansionFailBeforeLargeAllocation() throws Exception {
        byte[] decoded;try(var input=new GZIPInputStream(new ByteArrayInputStream(BcfTestData.resource("long-info.bcf")))){decoded=input.readAllBytes();}
        int boundary=9+ByteBuffer.wrap(decoded).order(ByteOrder.LITTLE_ENDIAN).getInt(5);byte[] header=Arrays.copyOf(decoded,boundary),record=Arrays.copyOfRange(decoded,boundary,decoded.length);
        var bad=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(BcfPreviewFrame.MAX_RECORD+1).putInt(0).array();
        assertTrue(assertThrows(IOException.class,()->query(synthetic(header,bad,1),"chr1:400-400")).getMessage().contains("16 MiB"));
        int repeats=(int)(BcfLocusReader.MAX_DATA_BYTES/record.length)+1;Path expanded=synthetic(header,record,repeats);
        assertTrue(assertThrows(IOException.class,()->query(expanded,"chr1:800000-800100")).getMessage().contains("128 MiB decode budget"));assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void changedInputsAndCancellationCannotPublishResultsOrLeaveAHelper() throws Exception {
        for(boolean changeIndex:List.of(false,true)) {
            Path source=fixture("variants",false),target=changeIndex?Path.of(source+".csi"):source;var changed=new AtomicBoolean();
            assertThrows(IOException.class,()->GenomeProcess.query(source,GenomeRegion.parse("chr1:200-200"),()->{
                if(GenomeProcess.activeChildren()>0&&changed.compareAndSet(false,true))try{Files.setLastModifiedTime(target,FileTime.fromMillis(Files.getLastModifiedTime(target).toMillis()+5000));}catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            }));assertTrue(changed.get());assertEquals(0,GenomeProcess.activeChildren());
        }
        Path source=fixture("dense",false);assertThrows(CancellationException.class,()->GenomeProcess.query(source,GenomeRegion.parse("chr1:95-105"),()->{if(GenomeProcess.activeChildren()>0)throw new CancellationException();}));assertEquals(0,GenomeProcess.activeChildren());
    }
    @Test public void onlyTerminalBcfNamesSelectTheBinaryTransport() {
        assertEquals(GenomeSourceKind.BCF,GenomeSourceKind.detect("VARIANTS.BCF"));assertNull(GenomeSourceKind.detect("variants.bcf.gz"));assertNull(GenomeSourceKind.detect("variants.bcf.csi"));
    }
}
