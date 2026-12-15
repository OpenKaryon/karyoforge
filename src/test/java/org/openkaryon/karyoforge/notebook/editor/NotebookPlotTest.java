package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.Color;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;

import static org.openkaryon.karyoforge.notebook.editor.NotebookEditorIntegrationTest.components;

public final class NotebookPlotTest extends BasePlatformTestCase {
    private static String svg(String body) {
        return "<svg xmlns='http://www.w3.org/2000/svg' width='100' height='100'>" + body + "</svg>";
    }

    private static String image(String format, int size) throws Exception {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(Color.BLUE);
            graphics.fillRect(0, 0, size, size);
        } finally { graphics.dispose(); }
        var bytes = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, bytes));
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private static int pixel(Image image, int x, int y) {
        var target = new BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB);
        var graphics = target.createGraphics();
        try {
            graphics.drawImage(image, 0, 0, null);
            return target.getRGB(x, y) & 0xffffff;
        } finally { graphics.dispose(); }
    }

    private static JsonArray output(String svg, String png) {
        var data = new JsonObject();
        if (svg != null) data.addProperty("image/svg+xml", svg);
        if (png != null) data.addProperty("image/png", png);
        data.addProperty("text/plain", "figure fallback");
        var output = new JsonObject();
        output.addProperty("output_type", "display_data");
        output.add("data", data);
        var outputs = new JsonArray();
        outputs.add(output);
        return outputs;
    }

    private static List<ImageIcon> render(JsonArray outputs) {
        var before = outputs.deepCopy();
        var queue = new NotebookPreviewQueue();
        var group = queue.new Group(() -> {});
        var panel = new NotebookOutputPreview().create(outputs, ignored -> null, group);
        PlatformTestUtil.waitWithEventsDispatching("Prepare plots", () -> !queue.pending(), 15);
        assertEquals(before, outputs);
        assertEquals("figure fallback", components(panel, JTextArea.class).getFirst().getText());
        return components(panel, JLabel.class).stream().map(JLabel::getIcon)
                .filter(ImageIcon.class::isInstance).map(ImageIcon.class::cast).toList();
    }

    public void testMatplotlibLocalGlyphAndClipPaint() {
        String source = "<?xml version='1.0'?>\n<!DOCTYPE svg PUBLIC '-//W3C//DTD SVG 1.1//EN' "
                + "'http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd'>\n"
                + "<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' width='72pt' "
                + "height='72pt' viewBox='0 0 72 72'><metadata><foreign xmlns='urn:ignored'>retained only in "
                + "JSON</foreign></metadata><defs><style>*{stroke-linejoin:round}</style><path id='glyph' d='M 0 0 L "
                + "3 0 L 3 3 Z'/><clipPath id='clip'><rect x='0' y='0' width='72' height='72'/></clipPath></defs><g "
                + "clip-path='url(#clip)'><rect x='18' y='18' width='36' height='36' "
                + "style='fill:#ff0000;stroke:none'/><use xlink:href='#glyph' x='1' y='1'/></g></svg>";
        var pictures = render(output(source, null));
        assertEquals(1, pictures.size());
        assertEquals(0xff0000, pixel(pictures.getFirst().getImage(), 48, 48));
    }

    public void testInlinePngAndJpegWithClipAndUse() throws Exception {
        for (String format : List.of("png", "jpeg")) {
            String uri = "data:image/" + format + ";base64," + image(format, 40);
            String source = svg("<defs><clipPath id='clip'><rect width='80' height='80'/></clipPath>"
                    + "<image id='tile' width='80' height='80' href='" + uri + "'/></defs>"
                    + "<g transform='translate(10 10)' clip-path='url(#clip)'><use href='#tile'/></g>");
            var preview = NotebookStaticSvg.prepare(source, 10_000);
            assertFalse(preview.reduced());
            assertTrue((pixel(preview.image(), 50, 50) & 255) > 240);
            var embedded = NotebookOutputImage.embedded(uri, 400, 1600);
            assertTrue(embedded.uri().startsWith("data:image/png;base64,"));
            assertEquals(1600L, embedded.sourcePixels());
            assertTrue(embedded.pixels() <= 400);
            try {
                NotebookOutputImage.embedded(uri, 400, 1599);
                fail("Source dimensions exceed budget");
            } catch (IllegalArgumentException expected) {}
        }
    }

    public void testNoExternalResourceAndNoEmbeddedSvgRequests() throws Exception {
        var hits = new java.util.concurrent.atomic.AtomicInteger();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/test";
            for (String uri : List.of(url, "file:///missing.png", "data:image/svg+xml;base64,PHN2Zy8+")) {
                var preview = NotebookStaticSvg.prepare(svg("<image width='100' height='100' href='" + uri
                        + "'/><rect width='100' height='100' fill='red'/>"), 10_000);
                assertTrue(preview.reduced());
                assertEquals(0xff0000, pixel(preview.image(), 50, 50));
            }
            assertEmpty(render(output("<!DOCTYPE svg SYSTEM '" + url + "'>" + svg("<text>x</text>"), null)));
            assertEquals(0, hits.get());
        } finally { server.stop(0); }
    }

    public void testRasterAlternativeAndIndependentBounds() throws Exception {
        String png = image("png", 100);
        String partial = svg("<foreignObject/><rect width='100' height='100' fill='red'/>");
        assertEquals(255, pixel(render(output(partial, png)).getFirst().getImage(), 50, 50));
        assertEquals(255, pixel(render(output(null, png)).getFirst().getImage(), 50, 50));
        assertEmpty(render(output(null, image("jpeg", 10))));
        var row = output(null, png);
        for (int i = 0; i < 5; i++) row.add(row.get(0));
        assertEquals(4, render(row).size());
        var big = output("<svg width='1000' height='1000'><rect width='1000' height='1000'/></svg>", null);
        big.add(big.get(0));
        big.add(big.get(0));
        var icons = render(big);
        assertEquals(2, icons.size());
        assertEquals(2_000_000, icons.stream().mapToInt(i -> i.getIconWidth() * i.getIconHeight()).sum());
    }

    public void testRejectedPlotsLeaveTheLiteralAlternative() throws Exception {
        String large = "data:image/png;base64," + image("png", 500);
        for (String source : List.of(
                svg("<g id='a'><use href='#a'/></g>"),
                svg("<g>".repeat(70) + "</g>".repeat(70)),
                "<svg width='1e300' height='1e300'/>",
                svg("<text>" + "x".repeat(1_000_001) + "</text>"),
                svg("<defs><image id='tile' width='100' height='100' href='" + large + "'/></defs>"
                        + "<use href='#tile'/>".repeat(17)),
                svg(("<image href='" + large + "'/>").repeat(17)))) {
            assertEmpty(render(output(source, null)));
        }
    }
}
