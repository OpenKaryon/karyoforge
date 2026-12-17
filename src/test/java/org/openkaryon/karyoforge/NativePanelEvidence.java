package org.openkaryon.karyoforge;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Optional offscreen evidence for test-owned components. Never captures the desktop. */
public final class NativePanelEvidence {
    private NativePanelEvidence() {}

    public static void capture(JComponent panel, String name, int width) throws IOException {
        String output = System.getenv("KARYOFORGE_TEST_PANEL_OUTPUT");
        if (output == null || output.isBlank()) return;
        var old = panel.getSize();
        try {
            panel.setSize(width, 600);
            for (int pass = 0; pass < 4; pass++) {
                layout(panel);
                panel.setSize(width, panel.getPreferredSize().height);
            }
            layout(panel);
            var image = new BufferedImage(width, panel.getHeight(), BufferedImage.TYPE_INT_RGB);
            var graphics = image.createGraphics();
            try { panel.printAll(graphics); } finally { graphics.dispose(); }
            var folder = Files.createDirectories(Path.of(output));
            ImageIO.write(image, "png", folder.resolve(name + "-" + width + ".png").toFile());
        } finally {
            panel.setSize(old);
            panel.revalidate();
        }
    }

    private static void layout(Container parent) {
        parent.doLayout();
        for (var child : parent.getComponents()) if (child.isVisible() && child instanceof Container panel) layout(panel);
    }
}
