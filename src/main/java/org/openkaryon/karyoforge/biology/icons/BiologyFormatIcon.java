package org.openkaryon.karyoforge.biology.icons;

import com.intellij.util.ui.JBUI;
import javax.swing.Icon;
import com.intellij.ui.icons.IconWithToolTip;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.util.EnumMap;

/** Newly drawn vector glyphs use native text color and scale without external artwork or fonts. */
final class BiologyFormatIcon implements IconWithToolTip {
    private static final EnumMap<BiologyIconKind, Icon> ICONS = new EnumMap<>(BiologyIconKind.class);
    private static final Path2D PAGE = page();
    static { for (var kind : BiologyIconKind.values()) ICONS.put(kind, new BiologyFormatIcon(kind)); }
    private final String label;
    private final String description;
    private BiologyFormatIcon(BiologyIconKind kind) { label = kind.label; description = kind.description; }
    @Override public String getToolTip(boolean composite) { return description; }
    static Icon forKind(BiologyIconKind kind) { return ICONS.get(kind); }
    @Override public int getIconWidth() { return JBUI.scale(16); }
    @Override public int getIconHeight() { return JBUI.scale(16); }
    @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
        var g = (Graphics2D) graphics.create();
        try {
            g.translate(x, y); g.scale(getIconWidth() / 16.0, getIconHeight() / 16.0);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Color color = component == null ? null : component.getForeground();
            if (color == null) color = UIManager.getColor("Label.foreground");
            g.setColor(color == null ? Color.GRAY : color); g.setStroke(new BasicStroke(.8f));
            g.draw(PAGE);
            Font font = UIManager.getFont("Label.font");
            g.setFont(font == null ? new Font(Font.DIALOG, Font.BOLD, 8) : font.deriveFont(Font.BOLD, 8f));
            var metrics = g.getFontMetrics();
            g.drawString(label, (16 - metrics.stringWidth(label)) / 2f, 12.3f);
        } finally { g.dispose(); }
    }
    private static Path2D page() {
        var path = new Path2D.Double();
        path.moveTo(2, 1); path.lineTo(10, 1); path.lineTo(14, 5); path.lineTo(14, 15);
        path.lineTo(2, 15); path.closePath();
        path.moveTo(10, 1); path.lineTo(10, 5); path.lineTo(14, 5);
        return path;
    }
}
