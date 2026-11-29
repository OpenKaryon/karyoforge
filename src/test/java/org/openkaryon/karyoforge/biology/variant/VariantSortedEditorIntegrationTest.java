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
import java.io.IOException;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class VariantSortedEditorIntegrationTest extends FileEditorManagerTestCase {
    private static LightProjectDescriptor descriptor;private String headless;private final List<VariantFilterEditor> created=new ArrayList<>();
    @Override protected LightProjectDescriptor getProjectDescriptor(){if(descriptor==null){var original=super.getProjectDescriptor();descriptor=new LightProjectDescriptor(){@Override public OpenProjectTask getOpenProjectOptions(){return original.getOpenProjectOptions();}};}return descriptor;}
    @Override protected TempDirTestFixture createTempDirTestFixture(){return new TempDirTestFixtureImpl();}
    @Override public void setUp(){super.setUp();headless=System.getProperty("intellij.progress.task.ignoreHeadless");System.setProperty("intellij.progress.task.ignoreHeadless","true");}
    @Override protected void tearDown()throws Exception{try{for(var editor:created)if(editor.isValid())Disposer.dispose(editor);}finally{if(headless==null)System.clearProperty("intellij.progress.task.ignoreHeadless");else System.setProperty("intellij.progress.task.ignoreHeadless",headless);super.tearDown();}}
    private VirtualFile source()throws Exception{StringBuilder source=new StringBuilder(VariantFilterTest.HEADER);for(int row=1;row<=205;row++)source.append(VariantOrderTest.row(row,Integer.toString(206-row),"t"+row));return myFixture.getTempDirFixture().createFile("sorted-"+System.nanoTime()+".vcf",source.toString());}
    private VariantFilterEditor editor(VirtualFile file,VariantEditorBackend.Opener opener){var editor=new VariantFilterEditor(getProject(),file,opener,new VariantFilterPresetSettings());created.add(editor);return editor;}
    private void done(CompletableFuture<Void> future){PlatformTestUtil.waitWithEventsDispatching("Sorted editor operation completes",future::isDone,40);future.join();}
    private void failed(CompletableFuture<Void> future){PlatformTestUtil.waitWithEventsDispatching("Sorted editor operation rejected",future::isDone,40);assertTrue(future.isCompletedExceptionally());}
    private void idle(VariantFilterEditor editor){PlatformTestUtil.waitWithEventsDispatching("Sorted editor is idle",()->!editor.busy(),40);}
    public void testRealWorkerSortsTheCompleteSourceAndFilteringRetainsTheActiveOrder()throws Exception{
        var editor=editor(source(),VariantEditorBackend::open);done(editor.reload());done(editor.sortBy(1,false));assertEquals(205,editor.matches());assertEquals("205",editor.table().getValueAt(0,1));assertTrue(editor.statusText().contains("POS descending"));done(editor.showPage(100));assertEquals("105",editor.table().getValueAt(0,1));
        editor.condition().setText("POS > 200");done(editor.applyFilter());assertEquals(5,editor.matches());assertEquals("205",editor.table().getValueAt(0,1));assertEquals("POS > 200",editor.appliedFilter());done(editor.sourceOrder());assertEquals("201",editor.table().getValueAt(0,1));assertTrue(editor.statusText().contains("Order: source"));done(editor.sortBy(1,true));assertEquals("201",editor.table().getValueAt(0,1));
    }
    public void testHeaderSortUsesTheSourceColumnAfterDraggingAndTogglesDirection()throws Exception{
        var fake=new Fake();var editor=editor(source(),(path,progress,check)->fake);done(editor.reload());done(editor.showColumns(new int[]{0,1}));done(editor.sortBy(0,false));assertEquals("205",editor.table().getValueAt(0,0));editor.table().moveColumn(0,1);var header=editor.table().getTableHeader();var rectangle=header.getHeaderRect(1);header.dispatchEvent(new MouseEvent(header,MouseEvent.MOUSE_CLICKED,System.currentTimeMillis(),0,rectangle.x+3,3,1,false,MouseEvent.BUTTON1));idle(editor);assertTrue(editor.statusText().contains("POS ascending"));assertEquals("1",editor.table().getValueAt(0,1));assertEquals(0,fake.lastColumn);
    }
    public void testExactPreviousPagesDoNotJumpToTheStartWhenPagesEndEarly()throws Exception{
        var fake=new Fake();fake.pageSize=3;var editor=editor(source(),(path,progress,check)->fake);done(editor.reload());done(editor.showPage(3));done(editor.showPage(6));done(editor.previousPage());assertEquals("4",editor.table().getValueAt(0,0));assertEquals(6,fake.lastBefore);
        done(editor.sortBy(0,false));done(editor.showPage(3));done(editor.showPage(6));done(editor.previousPage());assertEquals("202",editor.table().getValueAt(0,0));assertEquals(6,fake.lastBefore);done(editor.showPage(0));assertEquals("205",editor.table().getValueAt(0,0));
    }
    public void testCancelledLateSortReleasesOnlyItsNewOrderAndRetainsCompletedRows()throws Exception{
        var fake=new Fake();var editor=editor(source(),(path,progress,check)->fake);done(editor.reload());fake.block=true;var pending=editor.sortBy(0,false);PlatformTestUtil.waitWithEventsDispatching("Late sorter entered",fake.entered::get,20);editor.stop();fake.allow.set(true);failed(pending);PlatformTestUtil.waitWithEventsDispatching("Late order released",()->fake.releasedOrders.get()==1,20);assertEquals("1",editor.table().getValueAt(0,0));assertTrue(editor.statusText().contains("Stopped"));assertFalse(fake.closed.get());assertEquals(0,fake.releasedSelections.get());
    }
    public void testFailedSortAndFailedSourceOrderCannotReplaceTheAcceptedView()throws Exception{
        var fake=new Fake();var editor=editor(source(),(path,progress,check)->fake);done(editor.reload());done(editor.sortBy(0,false));fake.failSort=true;failed(editor.sortBy(0,true));assertEquals("205",editor.table().getValueAt(0,0));fake.failPage=true;failed(editor.sourceOrder());assertEquals("205",editor.table().getValueAt(0,0));assertEquals(0,fake.releasedOrders.get());fake.failPage=false;done(editor.showPage(100));assertEquals("105",editor.table().getValueAt(0,0));
    }
    public void testUnsavedTextRejectsSortingBeforeAnyBackendOperation()throws Exception{
        var file=source();var fake=new Fake();var editor=editor(file,(path,progress,check)->fake);done(editor.reload());var document=FileDocumentManager.getInstance().getDocument(file);assertNotNull(document);WriteCommandAction.runWriteCommandAction(getProject(),()->document.insertString(0,"unsaved"));failed(editor.sortBy(0,false));assertEquals(0,fake.sortCalls.get());assertEquals("1",editor.table().getValueAt(0,0));assertTrue(editor.statusText().contains("Save the Text"));
    }
    public void testClosingDuringSortPreventsLateAdoptionAndClosesTheOwnedBackend()throws Exception{
        var fake=new Fake();var editor=editor(source(),(path,progress,check)->fake);done(editor.reload());fake.block=true;var pending=editor.sortBy(0,false);PlatformTestUtil.waitWithEventsDispatching("Sorter entered before close",fake.entered::get,20);Disposer.dispose(editor);fake.allow.set(true);failed(pending);PlatformTestUtil.waitWithEventsDispatching("Closed late order reclaimed",()->fake.releasedOrders.get()==1,20);assertTrue(fake.closed.get());assertEquals(0,editor.matches());assertFalse(editor.isValid());
    }
    private static final class Fake implements VariantEditorBackend{
        final UUID cache=UUID.randomUUID();final AtomicBoolean entered=new AtomicBoolean(),allow=new AtomicBoolean(),closed=new AtomicBoolean();final AtomicInteger releasedOrders=new AtomicInteger(),releasedSelections=new AtomicInteger(),sortCalls=new AtomicInteger();volatile boolean block,failSort,failPage;int pageSize=100,lastColumn=-1,lastBefore=-1;
        @Override public VariantRuntime.Summary summary(){return new VariantRuntime.Summary(205,false,0,null,false,List.of(new VariantRuntime.Column("POS",VariantSchema.Kind.NUMBER,205,"position",false,false),new VariantRuntime.Column("NOTE",VariantSchema.Kind.TEXT,205,"literal note",false,false)));}
        @Override public VariantSelection.Handle select(String expression,Runnable check){check.run();return new VariantSelection.Handle(cache,UUID.randomUUID(),205,205,expression);}
        @Override public VariantOrder.Handle sort(VariantSelection.Handle selected,int column,boolean ascending,Runnable check)throws IOException{check.run();sortCalls.incrementAndGet();lastColumn=column;if(failSort)throw new IOException("Controlled sort failure");if(block){entered.set(true);while(!allow.get())java.util.concurrent.locks.LockSupport.parkNanos(1_000_000);}return new VariantOrder.Handle(selected,UUID.randomUUID(),column,ascending);}
        private List<VariantRuntime.Row> rows(int first,int next,int[] columns,boolean descending,Runnable check)throws IOException{check.run();if(failPage)throw new IOException("Controlled page failure");var rows=new ArrayList<VariantRuntime.Row>();for(int index=first;index<next;index++){int source=descending?204-index:index;rows.add(new VariantRuntime.Row(source,Arrays.stream(columns).mapToObj(column->new VariantRuntime.Cell(column==0?Integer.toString(source+1):"literal",false)).toList(),null,false));}return rows;}
        @Override public VariantRuntime.FilteredPage page(VariantSelection.Handle selected,int first,int[] columns,Runnable check)throws IOException{int next=Math.min(205,first+pageSize);return new VariantRuntime.FilteredPage(selected,first,next,columns,rows(first,next,columns,false,check));}
        @Override public VariantRuntime.FilteredPage pageBefore(VariantSelection.Handle selected,int end,int[] columns,Runnable check)throws IOException{lastBefore=end;int first=Math.max(0,end-pageSize);return new VariantRuntime.FilteredPage(selected,first,end,columns,rows(first,end,columns,false,check));}
        @Override public VariantRuntime.OrderedPage page(VariantOrder.Handle order,int first,int[] columns,Runnable check)throws IOException{int next=Math.min(205,first+pageSize);return new VariantRuntime.OrderedPage(order,first,next,columns,rows(first,next,columns,!order.ascending(),check));}
        @Override public VariantRuntime.OrderedPage pageBefore(VariantOrder.Handle order,int end,int[] columns,Runnable check)throws IOException{lastBefore=end;int first=Math.max(0,end-pageSize);return new VariantRuntime.OrderedPage(order,first,end,columns,rows(first,end,columns,!order.ascending(),check));}
        @Override public void release(VariantSelection.Handle selection){releasedSelections.incrementAndGet();}
        @Override public void release(VariantOrder.Handle order){releasedOrders.incrementAndGet();}
        @Override public void close(){closed.set(true);}
    }
}
