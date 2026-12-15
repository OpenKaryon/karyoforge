package org.openkaryon.karyoforge.notebook.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import javax.swing.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.openkaryon.karyoforge.notebook.editor.NotebookEditorIntegrationTest.components;

public final class NotebookHtmlPreviewTest extends BasePlatformTestCase {
    private static JsonArray bundle(String markup) {
        var data = new JsonObject();
        var fragments = new JsonArray();
        fragments.add(markup.substring(0, 3));
        fragments.add(markup.substring(3));
        data.add("text/html", fragments);
        data.addProperty("text/plain", "<html>literal alternative");
        var output = new JsonObject();
        output.addProperty("output_type", "display_data");
        output.add("data", data);
        var outputs = new JsonArray();
        outputs.add(output);
        return outputs;
    }

    private static void drain(NotebookPreviewQueue queue) {
        PlatformTestUtil.waitWithEventsDispatching("Prepare saved output", () -> !queue.pending(), 20);
    }

    public void testDataFrameWithUntrustedMarkupAndEarlyTextSelection() {
        var output = bundle("""
                <style>@import 'external.css'</style><form>secret</form>
                <script>alert('unsafe')</script><iframe src='file:///hidden'></iframe>
                <table class='dataframe'><tr><th colspan='99' onclick='call()'>Count</th></tr>
                <tr><td style='background:blue'><a href='https://invalid.invalid'>42</a>
                <img src='http://invalid.invalid/image'>&lt;img&gt;</td></tr></table>
                """);
        String original = output.toString();
        var queue = new NotebookPreviewQueue();
        var group = queue.new Group(() -> {});
        try {
            var panel = new NotebookOutputPreview().create(output, ignored -> null, group);
            var button = components(panel, JToggleButton.class).getFirst();
            button.doClick(0);
            drain(queue);
            var preview = components(panel, JEditorPane.class).getFirst();
            assertFalse(preview.isVisible());
            assertEquals("<html>literal alternative", components(panel, JTextArea.class).getFirst().getText());
            button.doClick(0);
            assertTrue(preview.isVisible());
            var html = preview.getText();
            assertTrue(html, html.contains("<table") && html.contains("Count") && html.contains("42"));
            for (String token : new String[]{"<script", "unsafe", "secret", "onclick", "href=", "src=", "external.css", "<img", "hidden"}) {
                assertFalse(html, html.contains(token));
            }
            assertEquals(original, output.toString());
        } finally { group.release(); }
    }

    public void testUnsupportedOutputAndOverLimitInputRemainLiteral() {
        var queue = new NotebookPreviewQueue();
        var group = queue.new Group(() -> {});
        try {
            for (String source : new String[]{"<script>run()</script>", "<b>" + "x".repeat(200_001)}) {
                var panel = new NotebookOutputPreview().create(bundle(source), ignored -> null, group);
                drain(queue);
                assertEmpty(components(panel, JEditorPane.class));
                assertFalse(components(panel, JToggleButton.class).getFirst().isEnabled());
                assertEquals("<html>literal alternative", components(panel, JTextArea.class).getFirst().getText());
            }
        } finally { group.release(); }
    }

    public void testTableLimitsAndNestedTables() {
        var html = NotebookStaticHtml.prepare("<table><tr><td colspan='90'><table><tr><td>x</td></tr></table></td>"
                + "<td>y</td>".repeat(80) + "</tr>" + "<tr><td>z</td></tr>".repeat(205) + "</table>");
        assertTrue(html.reduced());
        assertTrue(html.body().contains("colspan=\"50\""));
        assertEquals(1, html.body().split("<table>", -1).length - 1);
        assertEquals(200, html.body().split("<tr>", -1).length - 1);
        assertEquals(49, html.body().split("<td>y</td>", -1).length - 1);
    }

    public void testOnePublicationPerEventAndNoDeliveryToRemovedCells() {
        var queue = new NotebookPreviewQueue();
        var discarded = queue.new Group(() -> fail("Detached cell resized"));
        for (int i = 0; i < 50; i++) {
            assertTrue(discarded.enqueue("<b>old</b>", result -> fail("Stale preview")));
        }
        discarded.release();
        var delivered = new AtomicInteger();
        var atInput = new AtomicInteger();
        var group = queue.new Group(() -> {
            if (delivered.get() == 1) SwingUtilities.invokeLater(() -> atInput.set(delivered.get()));
        });
        try {
            for (int i = 0; i < 50; i++) {
                assertTrue(group.enqueue("<p>" + "x".repeat(3_900) + "</p>", result -> {
                    assertTrue(SwingUtilities.isEventDispatchThread());
                    if (result != null) delivered.incrementAndGet();
                }));
            }
            assertFalse(group.enqueue("<p>more</p>", result -> fail()));
            drain(queue);
            assertEquals(1, atInput.get());
            assertEquals(50, delivered.get());
        } finally { group.release(); }
    }
}
