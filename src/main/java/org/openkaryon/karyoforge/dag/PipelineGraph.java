package org.openkaryon.karyoforge.dag;

import java.util.List;

record PipelineGraph(List<Node> nodes, List<Edge> edges) {
    PipelineGraph {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
    }

    record Node(String id, String label) {}
    record Edge(String source, String target, String label) {}
}
