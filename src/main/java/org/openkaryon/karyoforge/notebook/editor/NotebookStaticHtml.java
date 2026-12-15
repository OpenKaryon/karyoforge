package org.openkaryon.karyoforge.notebook.editor;

import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/** Rebuild static markup from parsed text and a small tag allowlist; never retain source attributes/URLs/CSS. */
final class NotebookStaticHtml {
    static final int MAX_INPUT = 200_000;
    private static final Set<String> TAGS = Set.of("p", "div", "span", "table", "thead", "tbody", "tfoot", "tr", "th",
            "td", "b", "strong", "i", "em", "u", "pre", "code", "br", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "ul",
            "ol", "li", "blockquote", "sub", "sup");
    private static final Set<String> DROP = Set.of("script", "style", "iframe", "object", "embed", "svg", "math",
            "form", "input", "button", "textarea", "select", "template");
    record Preview(String body, boolean reduced) {}
    private int nodes, characters, rows;
    private boolean reduced;
    static Preview prepare(String source) {
        if (source.length() > MAX_INPUT)
            throw new IllegalArgumentException("HTML preview exceeds the 200k source limit");
        var renderer = new NotebookStaticHtml();
        var sourceDocument = Jsoup.parseBodyFragment(source);
        var output = Document.createShell("");
        output.outputSettings().prettyPrint(false);
        for (Node node : sourceDocument.body().childNodes()) {
            renderer.copy(node, output.body(), 0);
            if (renderer.nodes > 4_000 || renderer.characters >= 100_000) {
                renderer.reduced = true;
                break;
            }
        }
        return new Preview(output.body().html(), renderer.reduced);
    }
    private void copy(Node node, Element parent, int depth) {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
        if (++nodes > 4_000 || depth > 32 || characters >= 100_000) {
            reduced = true;
            return;
        }
        if (node instanceof TextNode text) {
            String value = text.getWholeText();
            int length = Math.min(value.length(), 100_000 - characters);
            if (length < value.length()) {
                reduced = true;
                if (length > 0 && Character.isHighSurrogate(value.charAt(length - 1))) length--;
            }
            characters += length;
            parent.appendChild(new TextNode(value.substring(0, length)));
            return;
        }
        if (!(node instanceof Element element))
            return;
        String tag = element.normalName();
        if (tag.equals("table")) {
            for (Element ancestor = parent; ancestor != null; ancestor = ancestor.parent()) {
                if (ancestor.normalName().equals("table")) {
                    reduced = true;
                    parent.appendText(" [nested table omitted] ");
                    return;
                }
            }
        }
        if (DROP.contains(tag)) {
            reduced = true;
            return;
        }
        if (tag.equals("tr") && ++rows > 200) {
            reduced = true;
            return;
        }
        Element target = parent;
        if (TAGS.contains(tag)) {
            target = parent.appendElement(tag);
            if (element.attributesSize() > 0)
                reduced = true;
            if (tag.equals("td") || tag.equals("th"))
                for (String name : new String[] {"colspan", "rowspan"}) {
                    String value = element.attr(name);
                    if (value.matches("[1-9][0-9]?"))
                        target.attr(name, Integer.toString(Math.min(50, Integer.parseInt(value))));
                }
        } else
            reduced = true;
        int columns = 0;
        for (Node child : element.childNodes()) {
            if (tag.equals("tr") && child instanceof Element cell
                    && (cell.normalName().equals("td") || cell.normalName().equals("th")) && ++columns > 50) {
                reduced = true;
                continue;
            }
            copy(child, target, depth + 1);
            if (nodes > 4_000 || characters >= 100_000) {
                reduced = true;
                break;
            }
        }
    }
}
