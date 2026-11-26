package org.openkaryon.karyoforge.dag;

import org.junit.Test;

import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.Assert.*;

public final class DotPipelineViewerTest {
    @Test public void readsAndRanksTheActualNextflowExport() throws IOException {
        try (var fixture = getClass().getResourceAsStream("/dag/nextflow_export.dot")) {
            assertNotNull(fixture);
            var graph = DotPipelineReader.read(fixture, () -> {});
            assertEquals(List.of("v0", "v1", "v2"), graph.nodes().stream().map(PipelineGraph.Node::id).toList());
            assertEquals("COUNT_SEQUENCES", graph.nodes().get(1).label());
            assertEquals(List.of(new PipelineGraph.Edge("v0", "v1", "sequences"),
                    new PipelineGraph.Edge("v1", "v2", "")), graph.edges());
            var layout = new PipelineLayout(graph, () -> {});
            assertTrue(layout.bounds("v0").x < layout.bounds("v1").x);
            assertTrue(layout.bounds("v1").x < layout.bounds("v2").x);
        }
    }

    @Test public void parsesGroupedEdgesPortsAndLiteralLabels() throws IOException {
        var graph = graph("""
                /* Graphviz attributes outside the viewer scope are ignored. */
                strict DiGraph "next flow" {
                  graph [rankdir=TB]
                  { source; "literal ->" } -> step:out:n -> sink [label="First" + " second"]
                  source -> step [label="Replaced edge"];
                  step [label=<<b>Line one</b><BR/>Line &lt;two&gt;<img src="file:///sample"/> >];
                  sink [label="Finished"];
                }
                """);
        assertEquals(4, graph.nodes().size());
        assertEquals(new PipelineGraph.Edge("source", "step", "Replaced edge"), graph.edges().getFirst());
        assertEquals(new PipelineGraph.Edge("literal ->", "step", "First second"), graph.edges().get(1));
        assertEquals(new PipelineGraph.Edge("step", "sink", "First second"), graph.edges().getLast());
        assertEquals("Line one\nLine <two> ", graph.nodes().stream()
                .filter(node -> node.id().equals("step")).findFirst().orElseThrow().label());
    }

    @Test public void boundsInvalidAndCancelledInputs() {
        assertThrows(IllegalArgumentException.class, () -> graph("graph ok { a -- b; }"));
        assertThrows(IllegalArgumentException.class, () -> graph("digraph ok { a -- b; }"));
        assertThrows(IllegalArgumentException.class, () -> graph("digraph ok { a [label=\"missing end] }"));
        assertThrows(IllegalArgumentException.class, () -> graph("digraph ok {" + "{".repeat(40) + "n" + "}".repeat(41)));
        var tooLarge = new ByteArrayInputStream(new byte[DotPipelineReader.MAX_BYTES + 1]);
        assertThrows(IllegalArgumentException.class, () -> DotPipelineReader.read(tooLarge, () -> {}));
        var invalid = new ByteArrayInputStream(new byte[]{(byte) 0xff});
        assertThrows(IllegalArgumentException.class, () -> DotPipelineReader.read(invalid, () -> {}));
        var input = new ByteArrayInputStream("digraph { a }".getBytes(StandardCharsets.UTF_8));
        assertThrows(CancellationException.class, () -> DotPipelineReader.read(input, () -> {
            throw new CancellationException();
        }));
    }

    @Test public void rejectsOversizedNodeListsAndExpandedEdgeGroups() {
        var nodes = IntStream.rangeClosed(0, 3_000).mapToObj(number -> "n" + number).collect(Collectors.joining(";"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> graph("digraph {" + nodes + "}"))
                .getMessage().contains("3,000 nodes"));
        var left = IntStream.rangeClosed(0, 100).mapToObj(number -> "l" + number).collect(Collectors.joining(";"));
        var right = IntStream.rangeClosed(0, 100).mapToObj(number -> "r" + number).collect(Collectors.joining(";"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> graph("digraph {{" + left + "} -> {" + right + "}}"))
                .getMessage().contains("10,000 edges"));
    }

    @Test public void paintsCyclesAndUsesPlainTooltips() throws IOException {
        var graph = graph("digraph { a -> b; b -> a; a -> a; a [label=\"<html><b>literal</b>\"]; }");
        var layout = new PipelineLayout(graph, () -> {});
        var canvas = new PipelineCanvas(graph, layout);
        canvas.setZoom(-1);
        assertEquals(0.25, canvas.zoom(), 0.0);
        canvas.setZoom(9);
        assertEquals(2.5, canvas.zoom(), 0.0);
        canvas.setZoom(1);
        canvas.setSize(canvas.getPreferredSize());
        var image = new BufferedImage(canvas.getWidth(), canvas.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            canvas.paint(graphics);
        } finally {
            graphics.dispose();
        }
        var box = layout.bounds("a");
        var event = new MouseEvent(canvas, MouseEvent.MOUSE_MOVED, 0, 0, box.x + 2, box.y + 2, 0, false);
        assertEquals("Node a: <html><b>literal</b>", canvas.getToolTipText(event));
        assertEquals(Boolean.TRUE, canvas.createToolTip().getClientProperty("html.disable"));
        assertNotEquals(image.getRGB(0, 0), image.getRGB(box.x + 12, box.y + 34));
    }

    private static PipelineGraph graph(String source) throws IOException {
        return DotPipelineReader.read(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), () -> {});
    }
}
