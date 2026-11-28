package org.openkaryon.karyoforge.biology.genome;

import javax.swing.JPanel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;

/** A native locus ruler and bounded record tracks; painting never reads source data. */
public final class GenomeTrackView extends JPanel implements Scrollable {
    private static final int FIRST_ROW = 58, ROW_HEIGHT = 22, LEFT = 132;
    private final Consumer<GenomeResult.Item> selection;
    private volatile GenomeResult result;
    private volatile int selected = -1;
    public GenomeTrackView(Consumer<GenomeResult.Item> selection) {
        this.selection = selection;
        setFont(UIManager.getFont("Label.font"));
        getAccessibleContext().setAccessibleName("Genome tracks");
        addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                var shown = result;
                if (shown == null || event.getY() < FIRST_ROW) return;
                int row = (event.getY() - FIRST_ROW) / ROW_HEIGHT;
                if (row < shown.items().size()) select(row);
            }
        });
    }
    void showResult(GenomeResult value) {
        result = value; selected = -1;
        if (value != null && !value.items().isEmpty()) select(0);
        revalidate(); repaint();
    }
    private void select(int index) {
        var shown = result;
        if (shown == null || index < 0 || index >= shown.items().size()) return;
        selected = index; selection.accept(shown.items().get(index)); repaint();
    }
    public GenomeResult snapshot() { return result; }
    public int getRecordCount() { var shown = result; return shown == null ? 0 : shown.items().size(); }
    public String getLocusText() { var shown = result; return shown == null ? "" : shown.region().toString(); }
    public String getSelectedName() {
        var shown = result; int row = selected;
        return shown == null || row < 0 || row >= shown.items().size() ? "" : shown.items().get(row).name();
    }
    @Override public Dimension getPreferredSize() { return new Dimension(800, Math.max(180, FIRST_ROW + getRecordCount() * ROW_HEIGHT + 16)); }
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        var g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(color("Label.foreground", Color.DARK_GRAY));
            var shown = result;
            if (shown == null) { g.drawString("Query an existing index to display genomic tracks.", 12, 28); return; }
            int width = Math.max(1, getWidth() - LEFT - 24);
            g.drawString(shown.region().contig(), 10, 20);
            g.drawLine(LEFT, 40, LEFT + width, 40);
            for (int tick = 0; tick <= 4; tick++) {
                int x = LEFT + width * tick / 4;
                long base = shown.region().start() + (long) (shown.region().length() - 1) * tick / 4;
                g.drawLine(x, 36, x, 44);
                String label = Long.toString(base);
                g.drawString(label, Math.max(LEFT, Math.min(getWidth() - g.getFontMetrics().stringWidth(label), x - 12)), 30);
            }
            Rectangle clip = g.getClipBounds();
            int first = clip == null ? 0 : Math.max(0, (clip.y - FIRST_ROW) / ROW_HEIGHT);
            int last = clip == null ? shown.items().size() : Math.min(shown.items().size(), (clip.y + clip.height - FIRST_ROW) / ROW_HEIGHT + 1);
            for (int row = first; row < last; row++) {
                var item = shown.items().get(row); int y = FIRST_ROW + row * ROW_HEIGHT;
                var labels = (Graphics2D) g.create();
                try { labels.clipRect(8, y, LEFT - 18, ROW_HEIGHT); labels.drawString(item.name(), 10, y + 15); }
                finally { labels.dispose(); }
                int start = Math.max(shown.region().start(), item.start()), end = Math.min(shown.region().end(), item.end());
                if (end < start) continue;
                int x = LEFT + (int) ((long) (start - shown.region().start()) * width / shown.region().length());
                int length = Math.max(2, (int) ((long) (end - start + 1) * width / shown.region().length()));
                g.setColor(color(row == selected ? "Table.selectionBackground" : "Component.borderColor", Color.GRAY));
                g.fillRoundRect(x, y + 4, length, 13, 4, 4);
                g.setColor(color("Label.foreground", Color.DARK_GRAY));
                if (item.reverse()) g.drawString("‹", Math.min(LEFT + width - 8, x + length - 8), y + 15);
                else g.drawString("›", x + 2, y + 15);
            }
        } finally { g.dispose(); }
    }
    private static Color color(String key, Color fallback) { var value = UIManager.getColor(key); return value == null ? fallback : value; }
    @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(800, 260); }
    @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return orientation == SwingConstants.VERTICAL ? ROW_HEIGHT : 32; }
    @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return orientation == SwingConstants.VERTICAL ? Math.max(ROW_HEIGHT, visible.height - ROW_HEIGHT) : Math.max(32, visible.width - 32); }
    @Override public boolean getScrollableTracksViewportWidth() { return true; }
    @Override public boolean getScrollableTracksViewportHeight() { return false; }
}
