package org.openkaryon.karyoforge.dag;

import com.intellij.ui.JBColor;

import javax.swing.JComponent;
import javax.swing.JToolTip;
import javax.swing.ToolTipManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseEvent;
import java.awt.geom.CubicCurve2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;

final class PipelineCanvas extends JComponent {
    private static final Color NODE_COLOR = new JBColor(new Color(235, 244, 250), new Color(48, 62, 74));
    private static final Color EDGE_COLOR = new JBColor(new Color(87, 104, 120), new Color(156, 174, 187));
    private final PipelineGraph graph;
    private final PipelineLayout layout;
    private double zoom;

    PipelineCanvas(PipelineGraph graph, PipelineLayout layout) {
        this.graph = graph;
        this.layout = layout;
        setOpaque(true);
        setBackground(JBColor.PanelBackground);
        setFont(javax.swing.UIManager.getFont("Label.font"));
        setToolTipText("");
        setZoom(1);
    }

    @Override public javax.accessibility.AccessibleContext getAccessibleContext() {
        if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {};
        return accessibleContext;
    }

    double zoom() { return zoom; }

    void setZoom(double factor) {
        zoom = Math.clamp(factor, 0.25, 2.5);
        var extent = layout.size();
        setPreferredSize(new Dimension((int) Math.ceil(extent.width * zoom), (int) Math.ceil(extent.height * zoom)));
        revalidate();
        repaint();
    }

    @Override protected void paintComponent(Graphics graphics) {
        var canvas = (Graphics2D) graphics.create();
        try {
            canvas.setColor(getBackground());
            var clip = canvas.getClipBounds();
            if (clip == null) {
                canvas.setClip(0, 0, getWidth(), getHeight());
                clip = canvas.getClipBounds();
            }
            canvas.fillRect(clip.x, clip.y, clip.width, clip.height);
            canvas.scale(zoom, zoom);
            canvas.setFont(getFont());
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            canvas.setStroke(new BasicStroke(1.4f));
            var visible = canvas.getClipBounds();
            for (var edge : graph.edges()) paintEdge(canvas, edge, visible);
            for (var node : graph.nodes()) {
                var box = layout.bounds(node.id());
                if (visible.intersects(box)) paintNode(canvas, node, box);
            }
        } finally {
            canvas.dispose();
        }
    }

    private void paintEdge(Graphics2D canvas, PipelineGraph.Edge edge, Rectangle visible) {
        var source = layout.bounds(edge.source());
        var target = layout.bounds(edge.target());
        var area = source.union(target);
        area.grow(56, 32);
        if (!visible.intersects(area)) return;

        double startX = source.getMaxX();
        double startY = source.getCenterY();
        double endX = target.getMinX();
        double endY = target.getCenterY();
        canvas.setColor(EDGE_COLOR);
        double angle;
        if (source.x < target.x) {
            canvas.draw(new Line2D.Double(startX, startY, endX, endY));
            angle = Math.atan2(endY - startY, endX - startX);
        } else {
            endX = target.getMaxX();
            double turnX = Math.max(startX, endX) + 30;
            boolean self = source == target;
            if (self) {
                startY -= 16;
                endY += 16;
            }
            canvas.draw(new CubicCurve2D.Double(startX, startY, turnX, startY, turnX, endY, endX, endY));
            angle = Math.PI;
        }
        var tip = new Point2D.Double(endX, endY);
        arrow(canvas, tip, angle - 0.45);
        arrow(canvas, tip, angle + 0.45);
        String caption = edge.label().substring(0, Math.min(edge.label().length(), 256));
        if (source.x < target.x && !caption.isBlank()) {
            String label = fit(canvas.getFontMetrics(), caption.replace('\n', ' '), 96);
            double centerX = (startX + endX) * 0.5;
            double centerY = (startY + endY) * 0.5;
            canvas.drawString(label, (float) (centerX - canvas.getFontMetrics().stringWidth(label) * 0.5), (float) (centerY - 6));
        }
    }

    private static void arrow(Graphics2D canvas, Point2D tip, double angle) {
        canvas.draw(new Line2D.Double(tip.getX(), tip.getY(),
                tip.getX() - 8 * Math.cos(angle), tip.getY() - 8 * Math.sin(angle)));
    }

    private void paintNode(Graphics2D canvas, PipelineGraph.Node node, Rectangle box) {
        canvas.setColor(NODE_COLOR);
        canvas.fillRoundRect(box.x, box.y, box.width, box.height, 10, 10);
        canvas.setColor(JBColor.border());
        canvas.drawRoundRect(box.x, box.y, box.width, box.height, 10, 10);
        canvas.setColor(JBColor.foreground());
        var metrics = canvas.getFontMetrics();
        String label = node.label().isBlank() ? node.id() : node.label();
        String[] lines = label.substring(0, Math.min(label.length(), 1536)).split("\n", 4);
        int spacing = metrics.getHeight();
        int count = Math.min(Math.min(3, lines.length), Math.max(1, (box.height - 10) / spacing));
        int baseline = box.y + (box.height - count * spacing) / 2 + metrics.getAscent();
        for (int row = 0; row < count; row++) {
            String line = fit(metrics, lines[row], box.width - 18);
            canvas.drawString(line, box.x + (box.width - metrics.stringWidth(line)) / 2, baseline + row * spacing);
        }
    }

    private static String fit(FontMetrics metrics, String text, int available) {
        if (text.length() <= 256 && metrics.stringWidth(text) <= available) return text;
        int low = 0;
        int high = Math.min(text.length(), 256);
        int width = available - metrics.stringWidth("…");
        while (low < high) {
            int middle = (low + high + 1) / 2;
            if (metrics.stringWidth(text.substring(0, middle)) <= width) low = middle;
            else high = middle - 1;
        }
        if (low > 0 && Character.isHighSurrogate(text.charAt(low - 1))) low--;
        return text.substring(0, low) + "…";
    }

    @Override public String getToolTipText(MouseEvent event) {
        for (var node : graph.nodes()) {
            if (layout.bounds(node.id()).contains(event.getX() / zoom, event.getY() / zoom)) {
                return "Node " + node.id().substring(0, Math.min(node.id().length(), 160)) + ": "
                        + node.label().substring(0, Math.min(node.label().length(), 512)).replace('\n', ' ');
            }
        }
        return null;
    }

    @Override public JToolTip createToolTip() {
        var tooltip = super.createToolTip();
        tooltip.putClientProperty("html.disable", true);
        return tooltip;
    }

    @Override public void removeNotify() {
        ToolTipManager.sharedInstance().unregisterComponent(this);
        super.removeNotify();
    }

    @Override public void addNotify() {
        super.addNotify();
        ToolTipManager.sharedInstance().registerComponent(this);
    }
}
