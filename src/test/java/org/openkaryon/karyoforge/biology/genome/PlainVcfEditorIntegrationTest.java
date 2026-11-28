package org.openkaryon.karyoforge.biology.genome;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.data.preview.PreviewEditor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

public final class PlainVcfEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if (descriptor==null) {
            var nativeDescriptor=super.getProjectDescriptor();
            descriptor=new LightProjectDescriptor(){@Override public OpenProjectTask getOpenProjectOptions(){return nativeDescriptor.getOpenProjectOptions();}};
        }
        return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    private VirtualFile source(String name)throws Exception {
        byte[] data,index;
        try(var in=getClass().getResourceAsStream("/genome/idx/linear.vcf")){data=in.readAllBytes();}
        try(var in=getClass().getResourceAsStream("/genome/idx/linear.vcf.idx")){index=in.readAllBytes();}
        var file=myFixture.getTempDirFixture().createFile(name,new String(data,java.nio.charset.StandardCharsets.UTF_8));
        Files.write(Path.of(file.toNioPath()+".idx"),index);Files.setLastModifiedTime(Path.of(file.toNioPath()+".idx"),Files.getLastModifiedTime(file.toNioPath()));return file;
    }
    private void waitFor(CompletableFuture<GenomeResult> future){PlatformTestUtil.waitWithEventsDispatching("Plain VCF query completes",future::isDone,35);}
    public void testRegisteredVcfPreservesTextPreviewAndQueriesActualOwnedRuntime()throws Exception {
        var file=source("registered.vcf");byte[] before=Files.readAllBytes(file.toNioPath());var manager=FileEditorManager.getInstance(getProject());
        try {
            var editors=manager.openFile(file,true);assertTrue(Arrays.stream(editors).anyMatch(TextEditor.class::isInstance));assertTrue(Arrays.stream(editors).anyMatch(PreviewEditor.class::isInstance));
            var editor=Arrays.stream(editors).filter(GenomeEditor.class::isInstance).map(GenomeEditor.class::cast).findFirst().orElseThrow();
            assertFalse(manager.getSelectedEditor(file) instanceof GenomeEditor);assertFalse(editor.isQuerying());assertEquals(0,GenomeProcess.activeChildren());
            manager.setSelectedEditor(file,GenomeEditorProvider.ID);assertFalse(editor.isQuerying());
            var result=editor.queryLocus("chr1:10-12");waitFor(result);assertEquals(2,result.join().items().size());assertEquals("span",editor.tracks().getSelectedName());
            assertTrue(editor.statusText(),editor.statusText().contains("VCF IDX linear"));assertTrue(Arrays.equals(before,Files.readAllBytes(file.toNioPath())));
        }finally{manager.closeFile(file);}
    }
    public void testOpeningAndSelectingUnindexedPlainVcfCreatesNoDocumentUndoOrHelper()throws Exception {
        var file=myFixture.getTempDirFixture().createFile("unindexed.vcf","##fileformat=VCFv4.2\n");var editor=new GenomeEditor(getProject(),file);
        try {
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));assertEquals(0,editor.getDocuments().length);assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
            editor.selectNotify();assertEquals(0,GenomeProcess.activeChildren());assertTrue(editor.statusText(),editor.statusText().contains("existing .idx"));
            var result=editor.queryLocus("chr1:10-12");waitFor(result);assertTrue(result.isCompletedExceptionally());assertFalse(Files.exists(Path.of(file.toNioPath()+".idx")));
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
        }finally{Disposer.dispose(editor);}
    }
    public void testUnsavedSourceAndStaleIndexPreserveLastCompletedVariants()throws Exception {
        var file=source("ownership.vcf");var editor=new GenomeEditor(getProject(),file);
        try {
            var first=editor.queryLocus("chr1:10-12");waitFor(first);assertEquals(2,first.join().items().size());
            var document=FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);
            WriteCommandAction.runWriteCommandAction(getProject(),()->document.setText(document.getText()+"#unsaved\n"));
            var unsaved=editor.queryLocus("chr1:50000-50001");waitFor(unsaved);assertTrue(unsaved.isCompletedExceptionally());assertTrue(editor.statusText(),editor.statusText().contains("Save the Text editor"));
            FileDocumentManager.getInstance().reloadFromDisk(document);
            Files.setLastModifiedTime(Path.of(file.toNioPath()+".idx"),FileTime.fromMillis(Files.getLastModifiedTime(file.toNioPath()).toMillis()-5000));
            var stale=editor.queryLocus("chr1:50000-50001");waitFor(stale);assertTrue(stale.isCompletedExceptionally());assertTrue(editor.statusText(),editor.statusText().contains("older"));
            assertEquals("chr1:10-12",editor.tracks().getLocusText());assertEquals(2,editor.tracks().getRecordCount());
        }finally{Disposer.dispose(editor);}
    }
}
