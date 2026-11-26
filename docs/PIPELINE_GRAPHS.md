# Pipeline graphs

Choose **Tools → KaryoForge → Open Pipeline DAG** and select a local Graphviz
DOT export. The **KaryoForge DAG** tool window shows directed dependencies
between steps and channels. Use **Zoom In**, **Zoom Out**, and **Actual Size**
or hover over a node to read its label. Open the export again after the
workflow writes a new graph.

The view displays a saved graph. Opening the file reads its UTF-8 contents
locally and never launches Graphviz, runs a workflow, or retrieves resources
named by attributes. Repeated node declarations share a single node.
Labels are rendered as plain text and styling attributes are ignored.

The viewer accepts directed graphs of up to 4,000,000 bytes, 3,000 nodes,
10,000 expanded edges, and 32 levels of graph or subgraph nesting. Invalid
files show a diagnostic and leave the previous graph visible.

The native tests read the checked-in Nextflow export, with three distinct
nodes and two directed edges, and exercise layout and the opening action.
