package org.openkaryon.karyoforge.biology.genome;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import com.intellij.util.ui.UIUtil;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

public final class BcfEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if(descriptor==null) {var nativeDescriptor=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){@Override public OpenProjectTask getOpenProjectOptions(){return nativeDescriptor.getOpenProjectOptions();}};}
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    private VirtualFile source(String name) throws Exception {
        var file=myFixture.getTempDirFixture().createFile(name,"");WriteAction.run(()->file.setBinaryContent(BcfTestData.resource("variants.bcf")));
        Path index=Path.of(file.toNioPath()+".csi");Files.write(index,BcfTestData.resource("variants.bcf.csi"));Files.setLastModifiedTime(index,Files.getLastModifiedTime(file.toNioPath()));return file;
    }
    private void waitFor(CompletableFuture<GenomeResult> future){PlatformTestUtil.waitWithEventsDispatching("BCF query completes",future::isDone,35);}
    public void testRegisteredBinaryBcfUsesActualOwnedCodecWithoutDocumentsUndoOrReferenceSelector() throws Exception {
        var file=source("registered.BCF");var manager=FileEditorManager.getInstance(getProject());byte[] before=Files.readAllBytes(file.toNioPath());
        try {
            var editor=Arrays.stream(manager.openFile(file,true)).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();manager.setSelectedEditor(file,GenomeEditorProvider.ID);
            assertFalse(editor.isQuerying());assertEquals(0,GenomeProcess.activeChildren());assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0,editor.getDocuments().length);assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
            assertNull(UIUtil.findComponentOfType(editor.getComponent(),TextFieldWithBrowseButton.class));
            var query=editor.queryLocus("chr1:205-205");waitFor(query);assertEquals(1,query.join().items().size());assertTrue(query.join().items().getFirst().detail().contains("9,.,1"));
            assertEquals("multi",editor.tracks().getSelectedName());assertTrue(editor.statusText(),editor.statusText().contains("BCF 2.2 CSI"));
            assertTrue(Arrays.equals(before,Files.readAllBytes(file.toNioPath())));assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0,GenomeProcess.activeChildren());
        } finally {manager.closeFile(file);}
    }
    public void testPassiveUnindexedBcfNeverCreatesAnIndexDocumentOrHelper() throws Exception {
        var file=source("unindexed.bcf");Files.delete(Path.of(file.toNioPath()+".csi"));var editor=new GenomeEditor(getProject(),file);
        try {
            editor.selectNotify();assertFalse(editor.isQuerying());assertEquals(0,GenomeProcess.activeChildren());assertTrue(editor.statusText(),editor.statusText().contains("existing .csi"));
            var query=editor.queryLocus("chr1:200-200");waitFor(query);assertTrue(query.isCompletedExceptionally());assertFalse(Files.exists(Path.of(file.toNioPath()+".csi")));assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
        } finally {Disposer.dispose(editor);}
    }
    public void testStaleMalformedAndDeletedIndexesPreserveLastCompletedVariants() throws Exception {
        var file=source("ownership.bcf");var editor=new GenomeEditor(getProject(),file);Path index=Path.of(file.toNioPath()+".csi");
        try {
            var first=editor.queryLocus("chr1:195-210");waitFor(first);assertEquals(2,first.join().items().size());
            Files.setLastModifiedTime(index,FileTime.fromMillis(Files.getLastModifiedTime(file.toNioPath()).toMillis()-5000));var stale=editor.queryLocus("chr1:220-221");waitFor(stale);assertTrue(stale.isCompletedExceptionally());assertTrue(editor.statusText(),editor.statusText().contains("older"));
            Files.writeString(index,"not a CSI");Files.setLastModifiedTime(index,Files.getLastModifiedTime(file.toNioPath()));var bad=editor.queryLocus("chr1:220-221");waitFor(bad);assertTrue(bad.isCompletedExceptionally());
            Files.delete(index);var missing=editor.queryLocus("chr1:220-221");waitFor(missing);assertTrue(missing.isCompletedExceptionally());assertTrue(editor.statusText(),editor.statusText().contains("existing .csi"));
            assertEquals(2,editor.tracks().getRecordCount());assertEquals("chr1:195-210",editor.tracks().getLocusText());assertEquals("target-snp",editor.tracks().getSelectedName());assertEquals(0,GenomeProcess.activeChildren());
        } finally {Disposer.dispose(editor);}
    }
}
