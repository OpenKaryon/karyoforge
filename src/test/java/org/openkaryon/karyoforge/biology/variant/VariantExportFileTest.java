package org.openkaryon.karyoforge.biology.variant;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class VariantExportFileTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    Path staging(Path directory)throws Exception {try(var paths=Files.list(directory)){return paths.filter(p->p.getFileName().toString().startsWith(".karyoforge-export-")&&p.getFileName().toString().endsWith(".tmp")).findFirst().orElseThrow();}}
    @Test public void lateCancellationRetainsExistingFileAfterCompleteStaging()throws Exception {
        Path target=temp.newFile().toPath();Files.writeString(target,"previous");var checks=new AtomicInteger();
        try(var file=new VariantExportFile(target,1024,()->{})) {file.output().write("replacement".getBytes());file.output().close();assertThrows(CancellationException.class,()->file.publish(1,()->{checks.incrementAndGet();throw new CancellationException();}));}
        assertEquals(1,checks.get());assertEquals("previous",Files.readString(target));try(var paths=Files.list(target.getParent())){assertEquals(List.of(target),paths.toList());}
    }
    @Test public void targetChangedOrAppearedDuringExportIsRetained()throws Exception {
        for(boolean existing:List.of(false,true)) {
            Path directory=temp.newFolder().toPath(),target=directory.resolve("out.tsv");if(existing)Files.writeString(target,"previous");
            try(var file=new VariantExportFile(target,1024,()->{})) {file.output().write("replacement".getBytes());file.output().close();Files.writeString(target,"user edit while exporting");assertThrows(IOException.class,()->file.publish(1,()->{}));}
            assertEquals("user edit while exporting",Files.readString(target));try(var paths=Files.list(directory)){assertEquals(List.of(target),paths.toList());}
        }
    }
    @Test public void equalLengthStagingTamperingFailsChecksumAndDoesNotPublish()throws Exception {
        Path directory=temp.newFolder().toPath(),target=directory.resolve("out.tsv");Files.writeString(target,"previous");
        try(var file=new VariantExportFile(target,1024,()->{})) {file.output().write("replacement".getBytes());file.output().close();
            Files.writeString(staging(directory),"REPLACEMENT");assertThrows(IOException.class,()->file.publish(1,()->{}));
        }
        assertEquals("previous",Files.readString(target));try(var paths=Files.list(directory)){assertEquals(List.of(target),paths.toList());}
    }
    @Test public void negativeBudgetAndPrematurePublicationNeverCreateOrReplaceFinalOutput()throws Exception {
        Path target=temp.getRoot().toPath().resolve("new.tsv");assertThrows(IllegalArgumentException.class,()->new VariantExportFile(target,0,()->{}));
        try(var file=new VariantExportFile(target,5,()->{})) {assertThrows(IOException.class,()->file.publish(0,()->{}));assertThrows(IOException.class,()->file.output().write(new byte[6]));}
        assertFalse(Files.exists(target));try(var paths=Files.list(target.getParent())){assertEquals(0,paths.count());}
    }
    @Test public void sourceValidationRunsAgainAfterOutputVerification()throws Exception {
        Path target=temp.newFile().toPath();Files.writeString(target,"previous");var checks=new AtomicInteger();
        try(var file=new VariantExportFile(target,1024,()->{})) {file.output().write("replacement".getBytes());file.output().close();assertThrows(IOException.class,()->file.publish(1,()->{if(checks.incrementAndGet()==2)throw new IOException("source changed");}));}
        assertEquals(2,checks.get());assertEquals("previous",Files.readString(target));
    }
    @Test public void replacedTemporaryBelongsToItsNewOwnerAndIsNeverDeleted()throws Exception {
        Path directory=temp.newFolder().toPath(),target=directory.resolve("out.tsv"),old=directory.resolve("moved-original.tmp");var file=new VariantExportFile(target,1024,()->{});file.output().write("replacement".getBytes());file.output().close();
        Path stage=staging(directory);
        Files.move(stage,old);Files.writeString(stage,"unrelated file");assertThrows(IOException.class,()->file.publish(1,()->{}));assertThrows(IOException.class,file::close);assertEquals("unrelated file",Files.readString(stage));
        assertFalse(Files.exists(target));
    }
    @Test public void directoryCannotBeUsedAsFinalTarget()throws Exception {
        assertThrows(IOException.class,()->new VariantExportFile(temp.newFolder().toPath(),1024,()->{}));
    }
}
