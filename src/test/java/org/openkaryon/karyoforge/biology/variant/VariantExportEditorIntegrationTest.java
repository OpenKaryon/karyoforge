package org.openkaryon.karyoforge.biology.variant;
import com.intellij.ide.impl.OpenProjectTask;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.FileEditorManagerTestCase;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.TempDirTestFixture;
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class VariantExportEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;private String headless;private final List<VariantFilterEditor> created=new ArrayList<>();
    @Override protected LightProjectDescriptor getProjectDescriptor(){if(descriptor==null){var original=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){@Override public OpenProjectTask getOpenProjectOptions(){return original.getOpenProjectOptions();}};}return descriptor;}
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    @Override public void setUp(){super.setUp();headless=System.getProperty("intellij.progress.task.ignoreHeadless");System.setProperty("intellij.progress.task.ignoreHeadless","true");}
    @Override protected void tearDown()throws Exception{try{for(var editor:created)if(editor.isValid())Disposer.dispose(editor);}finally{if(headless==null)System.clearProperty("intellij.progress.task.ignoreHeadless");else System.setProperty("intellij.progress.task.ignoreHeadless",headless);super.tearDown();}}
    private VirtualFile source()throws Exception{StringBuilder source=new StringBuilder(VariantFilterTest.HEADER);for(int row=1;row<=205;row++)source.append(VariantOrderTest.row(row,"1","t"+row));return myFixture.getTempDirFixture().createFile("export-"+System.nanoTime()+".vcf",source.toString());}
    private VariantFilterEditor editor(VirtualFile file,VariantEditorBackend.Opener opener){var editor=new VariantFilterEditor(getProject(),file,opener,new VariantFilterPresetSettings());created.add(editor);return editor;}
    private Path target()throws Exception{Path target=Files.createTempFile(Path.of(myFixture.getTempDirPath()),"output-",".tsv");Files.writeString(target,"previous");return target;}
    private void done(CompletableFuture<Void> future){PlatformTestUtil.waitWithEventsDispatching("Variant export completes",future::isDone,40);future.join();}
    private void failed(CompletableFuture<Void> future){PlatformTestUtil.waitWithEventsDispatching("Variant export rejects",future::isDone,40);assertTrue(future.isCompletedExceptionally());}
    private void entered(Fake fake){PlatformTestUtil.waitWithEventsDispatching("Export reaches publication guard",fake.entered::get,20);}
    private void finished(Fake fake){PlatformTestUtil.waitWithEventsDispatching("Export worker returns",fake.finished::get,20);}
    public void testRealWorkerExportsAcceptedFilterAndSortWithDraggedVisibleColumns()throws Exception{
        var file=source();byte[] original=file.contentsToByteArray();var editor=editor(file,VariantEditorBackend::open);done(editor.reload());done(editor.sortBy(1,false));editor.condition().setText("POS>200");done(editor.applyFilter());done(editor.showColumns(new int[]{8,1}));editor.table().moveColumn(0,1);editor.table().setRowSelectionInterval(0,0);done(editor.detailsView().completion());String completedDetails=editor.detailsText();editor.condition().setText("POS<0");Path target=target();done(editor.export(target,VariantExport.Format.TSV));assertEquals(completedDetails,editor.detailsText());
        assertEquals("POS\tT\n205\tt205\n204\tt204\n203\tt203\n202\tt202\n201\tt201\n",Files.readString(target));assertTrue(editor.statusText().startsWith("Exported 5 matching records"));assertEquals("POS>200",editor.appliedFilter());assertEquals("205",editor.table().getValueAt(0,0));
        done(editor.export(target,VariantExport.Format.VCF));String vcf=Files.readString(target);assertTrue(vcf.contains("##KaryoForgeFilter=\"POS>200\"\n#CHROM"));assertTrue(vcf.indexOf("chr1\t201\t")<vcf.indexOf("chr1\t205\t"));assertTrue(Arrays.equals(original,file.contentsToByteArray()));
    }
    public void testExportCapturesAcceptedViewAndCurrentHeaderOrderInsteadOfTheDraft()throws Exception{
        var fake=new Fake();var editor=editor(source(),(p,progress,check)->fake);done(editor.reload());done(editor.showColumns(new int[]{0,1}));done(editor.sortBy(0,false));editor.table().moveColumn(0,1);editor.condition().setText("POS<0");Path target=target();done(editor.export(target,VariantExport.Format.TSV));assertEquals("",fake.selected.expression());assertFalse(fake.sorted.ascending());assertTrue(Arrays.equals(new int[]{1,0},fake.columns));assertEquals("published",Files.readString(target));
        done(editor.export(target,VariantExport.Format.VCF));assertNull(fake.sorted);assertEquals(0,fake.columns.length);assertEquals(205,editor.matches());
    }
    public void testUnsavedTextRejectsExportBeforeCallingTheBackend()throws Exception{
        var file=source();var fake=new Fake();var editor=editor(file,(p,progress,check)->fake);done(editor.reload());var document=FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);WriteCommandAction.runWriteCommandAction(getProject(),()->document.insertString(0,"unsaved"));Path target=target();failed(editor.export(target,VariantExport.Format.VCF));assertEquals(0,fake.exports.get());assertEquals("previous",Files.readString(target));
    }
    public void testUnsavedTextDuringExportPreventsTheFinalTargetReplacement()throws Exception{
        var file=source();var fake=new Fake();fake.block=true;var editor=editor(file,(p,progress,check)->fake);done(editor.reload());Path target=target();var pending=editor.export(target,VariantExport.Format.VCF);entered(fake);var document=FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);WriteCommandAction.runWriteCommandAction(getProject(),()->document.insertString(0,"unsaved"));fake.allow.set(true);failed(pending);finished(fake);assertEquals("previous",Files.readString(target));assertEquals(205,editor.matches());assertFalse(fake.published.get());
    }
    public void testStopPreventsLatePublicationAndRetainsTheCompletedPage()throws Exception{
        var fake=new Fake();fake.block=true;var editor=editor(source(),(p,progress,check)->fake);done(editor.reload());Path target=target();var pending=editor.export(target,VariantExport.Format.TSV);entered(fake);editor.stop();fake.allow.set(true);failed(pending);finished(fake);assertEquals("previous",Files.readString(target));assertEquals("1",editor.table().getValueAt(0,0));assertFalse(fake.published.get());assertFalse(fake.closed.get());
    }
    public void testDisposePreventsPublicationAndClosesOnlyItsOwnedBackend()throws Exception{
        var fake=new Fake();fake.block=true;var editor=editor(source(),(p,progress,check)->fake);done(editor.reload());Path target=target();var pending=editor.export(target,VariantExport.Format.VCF);entered(fake);Disposer.dispose(editor);fake.allow.set(true);failed(pending);finished(fake);assertEquals("previous",Files.readString(target));assertFalse(fake.published.get());assertTrue(fake.closed.get());
    }
    public void testExportFailureRetainsThePriorViewAndTarget()throws Exception{
        var fake=new Fake();fake.fail=true;var editor=editor(source(),(p,progress,check)->fake);done(editor.reload());Path target=target();failed(editor.export(target,VariantExport.Format.TSV));assertEquals("previous",Files.readString(target));assertEquals("1",editor.table().getValueAt(0,0));assertEquals(205,editor.matches());assertTrue(editor.statusText().contains("Controlled export failure"));
    }
    private static final class Fake implements VariantEditorBackend {
        final UUID cache=UUID.randomUUID();final AtomicBoolean entered=new AtomicBoolean(),allow=new AtomicBoolean(),finished=new AtomicBoolean(),closed=new AtomicBoolean(),published=new AtomicBoolean();final AtomicInteger exports=new AtomicInteger();volatile boolean block,fail;VariantSelection.Handle selected;VariantOrder.Handle sorted;int[]columns;
        @Override public VariantRuntime.Summary summary(){return new VariantRuntime.Summary(205,false,0,null,false,List.of(new VariantRuntime.Column("POS",VariantSchema.Kind.NUMBER,205,"position",false,false),new VariantRuntime.Column("NOTE",VariantSchema.Kind.TEXT,205,"note",false,false)));}
        @Override public VariantSelection.Handle select(String expression,Runnable check){check.run();return new VariantSelection.Handle(cache,UUID.randomUUID(),205,205,expression);}
        @Override public VariantOrder.Handle sort(VariantSelection.Handle selection,int column,boolean ascending,Runnable check){check.run();return new VariantOrder.Handle(selection,UUID.randomUUID(),column,ascending);}
        private List<VariantRuntime.Row> rows(int first,int next,int[]columns,boolean descending){var rows=new ArrayList<VariantRuntime.Row>();for(int at=first;at<next;at++){int index=descending?204-at:at;rows.add(new VariantRuntime.Row(index,Arrays.stream(columns).mapToObj(column->new VariantRuntime.Cell(column==0?Integer.toString(index+1):"value",false)).toList(),null,false));}return rows;}
        @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selection,int first,int[]columns,Runnable check){check.run();int next=Math.min(205,first+100);return new VariantRuntime.FilteredPage(selection,first,next,columns,rows(first,next,columns,false));}
        @Override public VariantRuntime.OrderedPage page(VariantOrder.Handle order,int first,int[]columns,Runnable check){check.run();int next=Math.min(205,first+100);return new VariantRuntime.OrderedPage(order,first,next,columns,rows(first,next,columns,!order.ascending()));}
        @Override public VariantExport.Result export(VariantSelection.Handle selection,VariantOrder.Handle order,int[]columns,VariantExport.Format format,Path target,Runnable check,Runnable beforePublish)throws IOException {
            exports.incrementAndGet();selected=selection;sorted=order;this.columns=columns.clone();entered.set(true);
            try{if(block)while(!allow.get())java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);if(fail)throw new IOException("Controlled export failure");beforePublish.run();check.run();Files.writeString(target,"published");published.set(true);return new VariantExport.Result(selection.matches(),9,"00".repeat(32));}finally{finished.set(true);}
        }
        @Override public void release(VariantSelection.Handle selection){}
        @Override public void release(VariantOrder.Handle order){}
        @Override public void close(){closed.set(true);}
    }
}
