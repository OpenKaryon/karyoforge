package org.openkaryon.karyoforge.data.preview;

import com.intellij.openapi.actionSystem.impl.Utils;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.biology.genome.GenomeEditor;
import javax.swing.JButton;
import javax.swing.JTable;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.stream.Stream;

public final class EditorFileContextIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor(){
        if(descriptor==null){var original=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){
            @Override public OpenProjectTask getOpenProjectOptions(){return original.getOpenProjectOptions();}
        };}return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    private void owned(Component component, VirtualFile file, FileEditor editor){
        var context=Utils.createAsyncDataContext(component);
        assertSame(getProject(),CommonDataKeys.PROJECT.getData(context));
        assertSame(file,CommonDataKeys.VIRTUAL_FILE.getData(context));
        assertTrue(Arrays.equals(new VirtualFile[]{file},CommonDataKeys.VIRTUAL_FILE_ARRAY.getData(context)));
        assertSame(editor,PlatformDataKeys.FILE_EDITOR.getData(context));
        assertNull(CommonDataKeys.EDITOR.getData(context));
    }
    private static Stream<Component> descendants(Component root){
        return Stream.concat(Stream.of(root),root instanceof Container parent?Arrays.stream(parent.getComponents()).flatMap(EditorFileContextIntegrationTest::descendants):Stream.empty());
    }
    public void testOpenedPreviewPublishesItsSourceInsteadOfBorrowingTextContext() throws Exception {
        var file=myFixture.getTempDirFixture().createFile("opened.csv","id,value\n1,saved\n");
        var manager=FileEditorManager.getInstance(getProject());
        try{
            var editors=manager.openFile(file,true);
            var preview=Arrays.stream(editors).filter(PreviewEditor.class::isInstance).map(PreviewEditor.class::cast).findFirst().orElseThrow();
            manager.setSelectedEditor(file,DelimitedPreviewProvider.ID);
            var table=(JTable)preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("Opened record loaded",()->table.getRowCount()==1,20);
            owned(table,file,preview);
            for(var component:descendants(preview.getComponent()).filter(value->value instanceof JButton||value instanceof JTextArea).toList())owned(component,file,preview);
            assertEquals("id,value\n1,saved\n",Files.readString(file.toNioPath()));
        }finally{manager.closeFile(file);}
    }
    public void testTwoDetachedPreviewsKeepDistinctOwnersWithoutDocumentsOrUndo() throws Exception {
        var first=myFixture.getTempDirFixture().createFile("first.csv","id,value\n1,first\n");
        var second=myFixture.getTempDirFixture().createFile("second.csv","id,value\n2,second\n");
        var one=(PreviewEditor)new DelimitedPreviewProvider().createEditor(getProject(),first);
        var two=(PreviewEditor)new DelimitedPreviewProvider().createEditor(getProject(),second);
        try{
            owned(one.getPreferredFocusedComponent(),first,one);owned(two.getPreferredFocusedComponent(),second,two);
            owned(one.getPreferredFocusedComponent(),first,one);
            for(var file:new VirtualFile[]{first,second})assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(one));
            assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(two));
        }finally{Disposer.dispose(one);Disposer.dispose(two);}
    }
    public void testGenomeLocusCanvasDetailsAndControlsExposeTheSameSourceWithoutQuerying() throws Exception {
        var file=myFixture.getTempDirFixture().createFile("unindexed.fa",">chr1\nACGT\n");
        var genome=new GenomeEditor(getProject(),file);
        try{
            owned(genome.getPreferredFocusedComponent(),file,genome);owned(genome.tracks(),file,genome);
            for(var component:descendants(genome.getComponent()).filter(value->value instanceof JButton||value instanceof JTextArea).toList())owned(component,file,genome);
            assertFalse(genome.isQuerying());assertEquals(0,genome.tracks().getRecordCount());
            assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
            assertFalse(Files.exists(java.nio.file.Path.of(file.toNioPath()+".fai")));
        }finally{Disposer.dispose(genome);}
    }
    public void testDisposedEditorRootStopsPublishingFileAndOwner() throws Exception {
        var file=myFixture.getTempDirFixture().createFile("closed.csv","id,value\n1,saved\n");
        var preview=(PreviewEditor)new DelimitedPreviewProvider().createEditor(getProject(),file);
        var root=preview.getComponent();owned(root,file,preview);Disposer.dispose(preview);
        var context=Utils.createAsyncDataContext(root);
        assertNull(CommonDataKeys.VIRTUAL_FILE.getData(context));
        assertNull(CommonDataKeys.VIRTUAL_FILE_ARRAY.getData(context));
        assertNull(PlatformDataKeys.FILE_EDITOR.getData(context));
        assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
    }
}
