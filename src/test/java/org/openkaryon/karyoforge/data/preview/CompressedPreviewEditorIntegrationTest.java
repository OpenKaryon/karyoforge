package org.openkaryon.karyoforge.data.preview;

import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import org.openkaryon.karyoforge.biology.preview.BiologyPreviewProvider;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.stream.Stream;

public final class CompressedPreviewEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;
    @Override protected LightProjectDescriptor getProjectDescriptor() {
        if(descriptor==null){var original=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){
            @Override public OpenProjectTask getOpenProjectOptions(){return original.getOpenProjectOptions();}
        };}return descriptor;
    }
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    private VirtualFile compressed(String name,String text,boolean bgzf)throws Exception{
        var file=myFixture.getTempDirFixture().createFile(name,"");
        byte[] decoded=text.getBytes(StandardCharsets.UTF_8);
        byte[] source=bgzf?CompressedPreviewFixtures.bgzf(decoded,1024):CompressedPreviewFixtures.gzip(decoded);
        WriteAction.run(()->file.setBinaryContent(source));return file;
    }
    public void testRegisteredCompressedProvidersLoadWithoutCreatingSourceDocuments() throws Exception {
        String[] names={"actual.csv.gz","actual.bed.bgzip","actual.log.bgz"};
        String[] sources={"id,value\n01,0005\n","track name=owned\nchr1 0 9 interval\n","saved line\n"};
        var manager=FileEditorManager.getInstance(getProject());
        for(int i=0;i<names.length;i++){
            var file=compressed(names[i],sources[i],i>0);byte[] original=Files.readAllBytes(file.toNioPath());
            try{
                var editors=manager.openFile(file,true);
                var preview=Arrays.stream(editors).filter(PreviewEditor.class::isInstance).map(PreviewEditor.class::cast).findFirst().orElseThrow();
                manager.setSelectedEditor(file,i==0?DelimitedPreviewProvider.ID:i==1?BiologyPreviewProvider.ID:LogPreviewProvider.ID);
                var table=(JTable)preview.getPreferredFocusedComponent();
                PlatformTestUtil.waitWithEventsDispatching("Native compressed record appears",()->table.getRowCount()==1,20);
                assertTrue(status(preview).contains(i==0?"Gzip sequential decompression":"BGZF block seek"));
                assertFalse(table.isCellEditable(0,0));assertNull(FileDocumentManager.getInstance().getCachedDocument(file));
                assertFalse(UndoManager.getInstance(getProject()).isUndoAvailable(preview));
                assertFalse(button(preview,"Tail 64 KiB").isVisible());
                assertTrue(area(preview,"Preview record details").getText().contains("Decoded byte"));
                assertTrue(Arrays.equals(original,Files.readAllBytes(file.toNioPath())));
            }finally{manager.closeFile(file);}
        }
    }
    public void testBgzfPagingAndReloadRetainExactSavedSourceAndHeader() throws Exception {
        var file=compressed("pages.tsv.bgz","id\tvalue\n"+"01\t0005\n".repeat(201),true);
        var preview=(PreviewEditor)new DelimitedPreviewProvider().createEditor(getProject(),file);
        try{
            preview.selectNotify();var table=(JTable)preview.getPreferredFocusedComponent();
            PlatformTestUtil.waitWithEventsDispatching("First compressed page",()->table.getRowCount()==200,20);
            button(preview,"Next page").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Last compressed record",()->table.getRowCount()==1,20);
            assertEquals("0005",table.getValueAt(0,1));assertTrue(status(preview).contains("201–201"));
            button(preview,"Previous page").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Previous restores the first page",()->table.getRowCount()==200,20);
            assertEquals("id",table.getColumnName(0));assertTrue(area(preview,"Preview record details").getText().contains("Decoded byte 9"));
            button(preview,"Reload preview").doClick(0);
            PlatformTestUtil.waitWithEventsDispatching("Reload uses a new saved snapshot",()->!status(preview).startsWith("Reading"),20);
            assertEquals(200,table.getRowCount());
        }finally{Disposer.dispose(preview);}
    }
    public void testUnknownCompressedTypesStayBinaryAndKnownAssociationsArePreserved() throws Exception {
        var file=compressed("association.csv.bgzip","id,value\n1,x\n",true);
        var type=new DelimitedPreviewProvider.TextType().getOverriddenFileType(file);
        if(type!=null)assertTrue(type.isBinary());
        else assertSame(FileTypeManager.getInstance().getFileTypeByFileName(file.getName()),file.getFileType());
        var unrelated=myFixture.getTempDirFixture().createFile("unrelated.gz","");
        assertFalse(new DelimitedPreviewProvider().accept(getProject(),unrelated));
        assertFalse(new LogPreviewProvider().accept(getProject(),unrelated));
        assertFalse(new BiologyPreviewProvider().accept(getProject(),unrelated));
        assertNull(new DelimitedPreviewProvider.TextType().getOverriddenFileType(unrelated));
    }
    public void testStoppedCompressedReadCannotPublishAfterReplacementOrDisposal() throws Exception {
        String key="intellij.progress.task.ignoreHeadless",previous=System.getProperty(key);System.setProperty(key,"true");
        try{
            var file=compressed("cancel.log.gz","owned line\n".repeat(20000),false);
            var preview=(PreviewEditor)new LogPreviewProvider().createEditor(getProject(),file);
            try{
                preview.selectNotify();var table=(JTable)preview.getPreferredFocusedComponent();
                button(preview,"Stop reading").doClick(0);assertEquals("Reading stopped.",status(preview));
                button(preview,"Reload preview").doClick(0);
                PlatformTestUtil.waitWithEventsDispatching("Replacement compressed read completes",()->table.getRowCount()==200,20);
                button(preview,"Next page").doClick(0);Disposer.dispose(preview);PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
                assertFalse(preview.isValid());assertEquals(200,table.getRowCount());
            }finally{if(preview.isValid())Disposer.dispose(preview);}
        }finally{if(previous==null)System.clearProperty(key);else System.setProperty(key,previous);}
    }
    private static JButton button(PreviewEditor e,String name){return find(e.getComponent(),JButton.class).filter(b->name.equals(b.getText())).findFirst().orElseThrow();}
    private static JTextArea area(PreviewEditor e,String name){return find(e.getComponent(),JTextArea.class).filter(a->name.equals(a.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow();}
    private static String status(PreviewEditor e){return find(e.getComponent(),JLabel.class).filter(l->"Preview status".equals(l.getAccessibleContext().getAccessibleName())).findFirst().orElseThrow().getText();}
    private static <T extends Component> Stream<T> find(Component c,Class<T> type){
        Stream<T> current=type.isInstance(c)?Stream.of(type.cast(c)):Stream.empty();
        return c instanceof Container p?Stream.concat(current,Arrays.stream(p.getComponents()).flatMap(x->find(x,type))):current;
    }
}
