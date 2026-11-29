package org.openkaryon.karyoforge.biology.variant;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public final class VariantExportArtifactTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void reusedIdentityAndUnknownNeighborsRemainUntouched()throws Exception {
        var cache=VariantCache.create(temp.newFolder().toPath());UUID id=UUID.randomUUID();Path path=cache.directory().resolve(VariantExportArtifact.name(id)),neighbor=cache.directory().resolve("export-unknown.data");Files.writeString(path,"existing");Files.writeString(neighbor,"neighbor");
        try {assertThrows(IOException.class,()->VariantExportArtifact.prepare(cache,id));assertEquals("existing",Files.readString(path));VariantExportArtifact.reclaim(cache,UUID.randomUUID());assertEquals("neighbor",Files.readString(neighbor));VariantExportArtifact.reclaim(cache,id);assertFalse(Files.exists(path));assertEquals("neighbor",Files.readString(neighbor));}
        finally{Files.delete(neighbor);try(var lease=VariantCache.acquire(cache)){lease.delete();}}
    }
    @Test public void wrongLengthAndChecksumCannotPublishAndCleanupRetainsNeighbors()throws Exception {
        var cache=VariantCache.create(temp.newFolder().toPath());UUID id=UUID.randomUUID();Path path=cache.directory().resolve(VariantExportArtifact.name(id)),target=temp.newFile().toPath();Files.writeString(target,"previous");Files.writeString(path,"worker output");
        try {for(var expected:List.of(new VariantExport.Result(1,1,"00".repeat(32)),new VariantExport.Result(1,Files.size(path),"00".repeat(32))))try(var output=new VariantExportFile(target,10000,()->{})){assertThrows(IOException.class,()->VariantExportArtifact.publish(cache,id,expected,output,()->{},()->{}));assertEquals("previous",Files.readString(target));}
            VariantExportArtifact.reclaim(cache,id);assertFalse(Files.exists(path));
        }finally{try(var lease=VariantCache.acquire(cache)){lease.delete();}}
    }
    @Test public void artifactPreparationNeverAdoptsTheFinalUserTarget()throws Exception {
        var cache=VariantCache.create(temp.newFolder().toPath());UUID id=UUID.randomUUID();Path target=temp.newFile().toPath();Files.writeString(target,"previous");
        try{VariantExportArtifact.prepare(cache,id);assertFalse(Files.exists(cache.directory().resolve(VariantExportArtifact.name(id))));assertEquals("previous",Files.readString(target));VariantExportArtifact.reclaim(cache,id);}
        finally{try(var lease=VariantCache.acquire(cache)){lease.delete();}}
    }
}
