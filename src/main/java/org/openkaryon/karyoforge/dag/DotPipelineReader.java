package org.openkaryon.karyoforge.dag;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.openkaryon.karyoforge.dag.DotTokenizer.Kind.*;

final class DotPipelineReader {
    static final int MAX_BYTES = 4_000_000;
    private static final int MAX_NODES = 3_000;
    private static final int MAX_EDGES = 10_000;
    private static final int MAX_DEPTH = 32;
    private final DotTokenizer input;
    private final Map<String, PipelineGraph.Node> nodes = new LinkedHashMap<>();
    private final List<PipelineGraph.Edge> edges = new ArrayList<>();
    private final Map<Link, Integer> strictEdges = new LinkedHashMap<>();
    private boolean strict;

    private DotPipelineReader(String text, Runnable checkCanceled) {
        input = new DotTokenizer(text, checkCanceled);
    }

    static PipelineGraph read(InputStream stream, Runnable checkCanceled) throws IOException {
        var bytes = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int count; (count = stream.read(block, 0, Math.min(block.length, MAX_BYTES + 1 - bytes.size()))) != -1;) {
            checkCanceled.run();
            bytes.write(block, 0, count);
            if (bytes.size() > MAX_BYTES) throw new IllegalArgumentException("The DOT file exceeds 4,000,000 bytes.");
        }
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
            return new DotPipelineReader(text, checkCanceled).readGraph();
        } catch (CharacterCodingException invalid) {
            throw new IllegalArgumentException("The DOT file must be UTF-8.");
        }
    }

    private PipelineGraph readGraph() {
        strict = keyword("strict");
        if (strict) input.take();
        if (!keyword("digraph")) throw input.error("Expected a directed DOT graph (digraph)");
        input.take();
        if (!input.at(BRACE_OPEN)) input.identifier();
        input.require(BRACE_OPEN);
        readBlock(1);
        input.require(END);
        return new PipelineGraph(List.copyOf(nodes.values()), edges);
    }

    private Set<String> readBlock(int depth) {
        if (depth > MAX_DEPTH) throw input.error("The DOT graph exceeds 32 nested subgraphs");
        var members = new LinkedHashSet<String>();
        while (!input.at(BRACE_CLOSE)) {
            if (input.at(END)) throw input.error("Unclosed DOT graph or subgraph");
            if (input.at(SEPARATOR)) {
                input.take();
                continue;
            }
            if ((keyword("graph") || keyword("node") || keyword("edge"))
                    && input.following().kind() == BRACKET_OPEN) {
                input.take();
                attributes();
                continue;
            }
            if (input.peek().isIdentifier() && input.following().kind() == EQUALS) {
                input.take();
                input.take();
                input.identifier();
                continue;
            }
            var from = endpoint(depth);
            members.addAll(from);
            var links = new ArrayList<Link>();
            while (input.at(ARROW)) {
                input.take();
                var to = endpoint(depth);
                members.addAll(to);
                if ((long) from.size() * to.size() + edges.size() + links.size() > MAX_EDGES) {
                    throw input.error("The DOT graph exceeds 10,000 edges");
                }
                for (String source : from) for (String target : to) links.add(new Link(source, target));
                from = to;
            }
            String label = attributes();
            if (links.isEmpty()) {
                if (label != null && from.size() == 1) {
                    String id = from.iterator().next();
                    nodes.put(id, new PipelineGraph.Node(id, label));
                }
            } else {
                for (var link : links) addEdge(link, label);
            }
        }
        input.take();
        return members;
    }

    private Set<String> endpoint(int depth) {
        if (keyword("subgraph")) {
            input.take();
            if (!input.at(BRACE_OPEN)) input.identifier();
        } else if (!input.at(BRACE_OPEN)) {
            String id = input.identifier();
            if (input.at(COLON)) {
                input.take();
                input.identifier();
                if (input.at(COLON)) {
                    input.take();
                    input.identifier();
                }
            }
            if (!nodes.containsKey(id)) {
                if (nodes.size() >= MAX_NODES) throw input.error("The DOT graph exceeds 3,000 nodes");
                nodes.put(id, new PipelineGraph.Node(id, id));
            }
            return Set.of(id);
        }
        input.require(BRACE_OPEN);
        return readBlock(depth + 1);
    }

    private String attributes() {
        String label = null;
        while (input.at(BRACKET_OPEN)) {
            input.take();
            while (!input.at(BRACKET_CLOSE)) {
                if (input.at(SEPARATOR)) {
                    input.take();
                    continue;
                }
                String key = input.identifier();
                input.require(EQUALS);
                String value = input.identifier();
                if (key.equals("label")) label = value;
            }
            input.take();
        }
        return label;
    }

    private void addEdge(Link link, String label) {
        var edge = new PipelineGraph.Edge(link.source(), link.target(), label == null ? "" : label);
        if (strict) {
            var position = strictEdges.putIfAbsent(link, edges.size());
            if (position != null) {
                if (label != null) edges.set(position, edge);
                return;
            }
        }
        edges.add(edge);
    }

    private boolean keyword(String value) {
        return input.at(BARE) && input.peek().text().equalsIgnoreCase(value);
    }

    private record Link(String source, String target) {}
}
