package org.openkaryon.karyoforge.dag;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ranks the directed dependencies and keeps cycles and disconnected nodes visible. */
final class PipelineLayout {
    private static final int MARGIN = 36;
    private static final int WIDTH = 176;
    private static final int HEIGHT = 64;
    private final Map<String, Rectangle> bounds = new LinkedHashMap<>();
    private final Dimension size;

    PipelineLayout(PipelineGraph graph, Runnable checkCanceled) {
        var ranks = new LinkedHashMap<String, Integer>();
        var remaining = new LinkedHashMap<String, Integer>();
        Map<String, List<String>> successors = new LinkedHashMap<>();
        for (var node : graph.nodes()) {
            ranks.put(node.id(), 0);
            remaining.put(node.id(), 0);
            successors.put(node.id(), new ArrayList<>());
        }
        for (var edge : graph.edges()) {
            remaining.merge(edge.target(), 1, Integer::sum);
            successors.get(edge.source()).add(edge.target());
        }
        var ready = new ArrayDeque<String>();
        remaining.forEach((id, count) -> {
            if (count == 0) ready.addLast(id);
        });
        while (!ready.isEmpty()) {
            checkCanceled.run();
            String source = ready.removeFirst();
            int nextRank = ranks.get(source) + 1;
            for (String target : successors.get(source)) {
                ranks.merge(target, nextRank, Math::max);
                if (remaining.merge(target, -1, Integer::sum) == 0) ready.addLast(target);
            }
        }
        var rows = new LinkedHashMap<Integer, Integer>();
        int right = 315;
        int bottom = 120;
        for (var node : graph.nodes()) {
            int rank = ranks.get(node.id());
            int row = rows.merge(rank, 1, Integer::sum) - 1;
            var box = new Rectangle(MARGIN + rank * 260, MARGIN + row * 104, WIDTH, HEIGHT);
            bounds.put(node.id(), box);
            right = Math.max(right, box.x + box.width);
            bottom = Math.max(bottom, box.y + box.height);
        }
        size = new Dimension(right + MARGIN, bottom + MARGIN);
    }

    Rectangle bounds(String id) { return bounds.get(id); }

    Dimension size() { return new Dimension(size); }
}
