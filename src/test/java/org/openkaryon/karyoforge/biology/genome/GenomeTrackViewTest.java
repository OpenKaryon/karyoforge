package org.openkaryon.karyoforge.biology.genome;

import org.junit.Test;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public final class GenomeTrackViewTest {
    private static GenomeResult result(GenomeRegion region, List<GenomeResult.Item> items) {
        return new GenomeResult(region, "owned indexed data", items, List.of(), false, 4, 20);
    }
    private static void paint(GenomeTrackView view, Rectangle clip) {
        view.setSize(800, 200);
        var image = new BufferedImage(800, 200, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { if(clip!=null)graphics.setClip(clip);view.paint(graphics); } finally { graphics.dispose(); }
    }
    @Test public void emptyAndSingleBaseRulersPaintWithoutDataOrZeroDivision() {
        var view = new GenomeTrackView(item -> {});
        paint(view, null); assertEquals(0, view.getRecordCount());
        view.showResult(result(new GenomeRegion("chr1", 1, 1), List.of(new GenomeResult.Item("reference", "chr1", 1, 1, false, "A"))));
        paint(view, null); assertEquals("chr1:1-1", view.getLocusText());
    }
    @Test public void aNativeMouseClickSelectsItsTrackAndKeepsTheImmutableSnapshot() {
        var selections = new AtomicInteger(); var view = new GenomeTrackView(item -> selections.incrementAndGet());
        var expected = result(new GenomeRegion("chr1", 5, 12), List.of(new GenomeResult.Item("reference", "selected", 5, 12, false, "ACGTACGT")));
        view.showResult(expected); assertEquals(1, selections.get());
        view.dispatchEvent(new MouseEvent(view, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, 160, 68, 1, false, MouseEvent.BUTTON1));
        assertEquals(2, selections.get()); assertEquals("selected", view.getSelectedName()); assertSame(expected, view.snapshot());
    }
    @Test public void largeCoordinatesOutsideRecordsAndClippedGraphicsAreSafe() {
        var region = new GenomeRegion("chr1", Integer.MAX_VALUE - 100, Integer.MAX_VALUE);
        var view = new GenomeTrackView(item -> {});
        view.showResult(result(region, List.of(new GenomeResult.Item("alignment", "outside", 1, 4, false, "owned"),
                new GenomeResult.Item("alignment", "reverse", region.start(), region.end(), true, "owned"))));
        paint(view, new Rectangle(0, 0, 800, 180)); assertEquals(2, view.getRecordCount());
    }
    @Test public void maximumRowsHaveBoundedScrollGeometryAndCanBeCleared() {
        var view = new GenomeTrackView(item -> {}); var item = new GenomeResult.Item("reference", "owned", 1, 4, false, "ACGT");
        view.showResult(result(new GenomeRegion("chr1", 1, 4), java.util.Collections.nCopies(2000, item)));
        assertTrue(view.getPreferredSize().height < 50000); paint(view, new Rectangle(0, 100, 800, 100));
        view.showResult(null); assertEquals(0, view.getRecordCount()); assertEquals("", view.getSelectedName());
    }
}
