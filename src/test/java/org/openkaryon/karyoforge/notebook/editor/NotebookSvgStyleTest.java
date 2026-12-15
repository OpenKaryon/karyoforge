package org.openkaryon.karyoforge.notebook.editor;

import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.awt.image.BufferedImage;
import javax.swing.ImageIcon;

/** Verify scientific SVG style fidelity against actual raster pixels, not just generated attribute text. */
public final class NotebookSvgStyleTest extends BasePlatformTestCase {
    private static String svg(String body) {
        return "<svg xmlns='http://www.w3.org/2000/svg' width='120' height='80' viewBox='0 0 120 80'>" + body
                + "</svg>";
    }
    private static BufferedImage render(String body) throws Exception {
        var result = NotebookStaticSvg.prepare(svg(body), 1_000_000);
        var icon = new ImageIcon(result.image());
        var pixels = new BufferedImage(icon.getIconWidth(), icon.getIconHeight(), BufferedImage.TYPE_INT_ARGB);
        var graphics = pixels.createGraphics();
        try {
            icon.paintIcon(null, graphics, 0, 0);
        } finally {
            graphics.dispose();
            result.image().flush();
        }
        return pixels;
    }
    private static void samePixels(String expected, String actual) throws Exception {
        var reference = render(expected);
        var styled = render(actual);
        try {
            int nonempty = 0;
            for (int y = 0; y < reference.getHeight(); y++)
                for (int x = 0; x < reference.getWidth(); x++) {
                    int pixel = reference.getRGB(x, y);
                    if ((pixel >>> 24) != 0)
                        nonempty++;
                    assertEquals("CSS rendering differs at " + x + "," + y, pixel, styled.getRGB(x, y));
                }
            assertTrue("Reference must contain actual painted content", nonempty > 20);
        } finally {
            reference.flush();
            styled.flush();
        }
    }
    public void testStylesheetClassesIdsInlineAndImportantFollowCascade() throws Exception {
        var image = render("<style>.swatch{fill:red}.swatch{fill:#00ff00} "
                + "#specific{fill:blue}.critical{fill:red!important}</style>"
                + "<rect class='swatch' x='0' y='0' width='30' height='60' fill='black'/>"
                + "<rect class='swatch' id='specific' x='30' y='0' width='30' height='60'/>"
                + "<rect class='swatch' x='60' y='0' width='30' height='60' style='fill:yellow'/>"
                + "<rect class='swatch critical' x='90' y='0' width='30' height='60' style='fill:blue'/>");
        try {
            assertEquals(0x00ff00, image.getRGB(15, 30) & 0xffffff);
            assertEquals(0x0000ff, image.getRGB(45, 30) & 0xffffff);
            assertEquals(0xffff00, image.getRGB(75, 30) & 0xffffff);
            assertEquals(0xff0000, image.getRGB(105, 30) & 0xffffff);
        } finally {
            image.flush();
        }
    }
    public void testFontShorthandInheritanceAndCurrentColorMatchExplicitSvg() throws Exception {
        samePixels("<g color='#b40000' font-family='Dialog' font-size='18px' font-style='italic' "
                        + "font-weight='bold'><text x='5' y='40' fill='currentColor'>Ω chart</text></g>",
                "<style>.chart{color:#b40000;font:italic bold 18px Dialog}.chart > text{fill:currentColor}</style><g "
                        + "class='chart'><text x='5' y='40'>Ω chart</text></g>");
    }
    public void testDescendantChildAdjacentSiblingAndRootSelectors() throws Exception {
        samePixels("<g fill='blue'><rect x='0' y='0' width='20' height='60' fill='red'/><rect x='20' y='0' width='20' "
                        + "height='60' fill='green'/><g><rect x='40' y='0' width='20' height='60' "
                          + "fill='yellow'/></g><rect "
                        + "x='60' y='0' width='20' height='60' fill='purple'/></g>",
                "<style>:root{fill:blue}.chart > rect:first-child{fill:red}.chart > rect + rect{fill:green}.chart "
                        + ".nested rect{fill:yellow}.nested ~ rect{fill:purple}</style><g class='chart'><rect x='0' "
                          + "y='0' "
                        + "width='20' height='60'/><rect x='20' y='0' width='20' height='60'/><g class='nested'><rect "
                          + "x='40' "
                        + "y='0' width='20' height='60'/></g><rect x='60' y='0' width='20' height='60'/></g>");
    }
    public void testCssLocalGradientAndClipMatchExplicitReferences() throws Exception {
        String defs = "<defs><linearGradient id='ramp'><stop offset='0%' stop-color='red'/><stop offset='100%' "
                + "stop-color='blue'/></linearGradient><clipPath id='crop'><rect width='80' "
                + "height='80'/></clipPath></defs>";
        samePixels(defs + "<rect width='120' height='80' fill='url(#ramp)' clip-path='url(#crop)'/>",
                defs
                        + ("<style>.series{fill:url('#ramp');clip-path:url(#crop)}</style><rect class='series' "
                                + "width='120' height='80'/>"));
    }
    public void testCssReferenceCycleAndComplexityLimitAreRejectedBeforeRasterization() throws Exception {
        for (String body : new String[] {"<style>.loop{clip-path:url(#clip)}</style><defs><clipPath id='clip'><use "
                             + "href='#loop'/></clipPath></defs><g id='loop' class='loop'><rect width='50' "
                               + "height='50'/></g>",
                     "<style>"
                             + ".many{fill:red}".repeat(1_000)
                             + "</style><rect class='many' width='50' height='50'/>"}) {
            try {
                var unexpected = NotebookStaticSvg.prepare(svg(body), 1_000_000);
                unexpected.image().flush();
                fail("Cyclic or over-budget CSS must use the retained source fallback");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("limit"));
            }
        }
    }
    public void testStylesheetImportsFontFacesAndEscapedUrlsAreNotFetched() throws Exception {
        var hits = new java.util.concurrent.atomic.AtomicInteger();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/resource", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/resource";
            String source = "<style>@import url('" + url + "');@font-face{font-family:Remote;src:url('" + url
                    + "')} .safe {fill:rgb(0,255,0);stroke:url('" + url + "')} .safe{fill:u/**/rl('" + url
                    + "')} .safe{fill:u\\72l('" + url
                    + "')}</style><rect class='safe' width='120' height='80' stroke='none'/>";
            var image = render(source);
            try {
                assertEquals(0x00ff00, image.getRGB(60, 40) & 0xffffff);
            } finally {
                image.flush();
            }
            assertEquals("CSS parsing, font selection and rasterization cannot fetch source resources", 0, hits.get());
        } finally {
            server.stop(0);
        }
    }
    public void testManyClassedScientificMarksRemainRenderableButUniversalWorkIsBounded() throws Exception {
        var source = new StringBuilder("<style>");
        for (int i = 0; i < 80; i++) source.append(".c").append(i).append("{fill:#00ff00}");
        source.append("</style><rect class='c1' width='120' height='80'/>");
        for (int i = 0; i < 2000; i++)
            source.append("<rect class='c").append(i % 80).append("' x='0' y='10000' width='1' height='1'/>");
        var actual = render(source.toString());
        try {
            assertEquals(0x00ff00, actual.getRGB(60, 40) & 0xffffff);
        } finally {
            actual.flush();
        }
        String expensive = "<style>"
                + "*{fill:red}".repeat(256) + "</style>"
                + "<rect width='1' height='1'/>".repeat(1000);
        try {
            var unexpected = NotebookStaticSvg.prepare(svg(expensive), 1_000_000);
            unexpected.image().flush();
            fail("Unselective CSS work must be bounded");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("matching limit"));
        }
    }
    public void testLargeInlinePlotKeepsExistingSvgBudget() throws Exception {
        String source = "<rect width='120' height='80' style='fill:#00ff00;stroke:none'/>"
                + "<rect y='10000' width='1' height='1' style='fill:#00ff00;stroke:none'/>".repeat(2200);
        var image = render(source);
        try {
            assertEquals(0x00ff00, image.getRGB(60, 40) & 0xffffff);
        } finally {
            image.flush();
        }
    }
}
