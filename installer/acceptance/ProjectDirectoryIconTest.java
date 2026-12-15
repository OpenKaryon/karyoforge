package org.openkaryon.karyoforge.qa;
import com.intellij.ide.ui.ProductIcons;
import com.intellij.openapi.application.ex.ApplicationInfoEx;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.awt.image.BufferedImage;
import javax.swing.Icon;

/** Native installed-VM icon service used by GotoProjectDirAction; component dimensions, not desktop input. */
public final class ProjectDirectoryIconTest extends BasePlatformTestCase {
    public void testProjectDirectoryAndProjectTreeUseTheSmallBrandedIcon() throws Exception {
        // Test mode starts with dummy 1px icons; enable the actual production icon manager/rasterizer.
        com.intellij.ui.IconManager.Companion.activate(null);
        com.intellij.openapi.util.IconLoader.activate();
        assertEquals("com.intellij.ui.icons.CoreIconManager",
                com.intellij.ui.IconManager.getInstance().getClass().getName());
        var info = ApplicationInfoEx.getInstanceEx();
        assertEquals("/karyoforge_16.svg", info.getSmallApplicationSvgIconUrl());
        var icons = ProductIcons.getInstance();
        Icon toolbar = icons.getProjectIcon(), tree = icons.getProjectNodeIcon();
        assertEquals(16, toolbar.getIconWidth());
        assertEquals(16, toolbar.getIconHeight());
        assertEquals(16, tree.getIconWidth());
        assertEquals(16, tree.getIconHeight());
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            toolbar.paintIcon(null, graphics, 0, 0);
        } finally {
            graphics.dispose();
        }
        assertTrue("The icon must have visible pixels",
                java.util.Arrays.stream(image.getRGB(0, 0, 16, 16, null, 0, 16))
                        .anyMatch(pixel -> (pixel >>> 24) != 0));
    }
}
