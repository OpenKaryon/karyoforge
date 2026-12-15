package org.openkaryon.karyoforge.notebook.editor;

import java.util.*;
import java.util.regex.*;
import org.w3c.dom.*;

/** Compile bounded static author CSS into presentation attributes before the SVG renderer sees the document. */
final class NotebookSvgStyles {
    private static final int MAX_SOURCE = 64_000, MAX_SELECTORS = 512, MAX_DECLARATIONS = 2048, MAX_WORK = 250_000;
    private static final Pattern IMPORTANT = Pattern.compile("(?i)!\\s*important\\s*$");
    private static final Pattern LOCAL_URL =
            Pattern.compile("(?i)^url\\(\\s*(['\"]?)(#[-A-Za-z_][-A-Za-z_0-9.:]{0,127})\\1\\s*\\)$");
    private static final Pattern SIZE =
            Pattern.compile("(?<![-A-Za-z0-9_])([0-9]*\\.?[0-9]+(?:px|pt|pc|em|rem|ex|%))(?:/[^\\s]+)?\\s+(.+)");
    private static final Pattern NAME = Pattern.compile("[-A-Za-z_][-A-Za-z_0-9]*");
    private final List<Rule> rules = new ArrayList<>();
    private final Map<Element, Map<String, Value>> winners = new IdentityHashMap<>();
    private final Map<Element, Set<String>> classTokens = new IdentityHashMap<>();
    private final Map<String, List<Element>> byClass = new HashMap<>(), byTag = new HashMap<>();
    private final Map<String, Element> byId = new HashMap<>();
    private int sourceSize, declarations, work;
    private long order;
    private boolean reduced;
    private record Declaration(String name, String value, boolean important, long order) {}
    private record Rule(Selector selector, List<Declaration> declarations) {}
    private record Value(Declaration declaration, boolean inline, Selector selector) {
        boolean beats(Value old) {
            int compare = Boolean.compare(declaration.important, old.declaration.important);
            if (compare == 0)
                compare = Boolean.compare(inline, old.inline);
            if (compare == 0)
                compare = Integer.compare(selector.ids, old.selector.ids);
            if (compare == 0)
                compare = Integer.compare(selector.classes, old.selector.classes);
            if (compare == 0)
                compare = Integer.compare(selector.types, old.selector.types);
            if (compare == 0)
                compare = Long.compare(declaration.order, old.declaration.order);
            return compare >= 0;
        }
    }
    static boolean apply(Element root) {
        var compiler = new NotebookSvgStyles();
        var elements = new ArrayList<Element>();
        var sheets = new ArrayList<Element>();
        collect(root, elements, sheets);
        for (var element : elements) {
            compiler.byTag.computeIfAbsent(element.getLocalName(), key -> new ArrayList<>()).add(element);
            if (element.hasAttribute("id"))
                compiler.byId.put(element.getAttribute("id"), element);
            Set<String> tokens = element.getAttribute("class").isBlank()
                    ? Set.of()
                    : Set.copyOf(Arrays.asList(element.getAttribute("class").trim().split("\\s+")));
            compiler.classTokens.put(element, tokens);
            for (String token : tokens) compiler.byClass.computeIfAbsent(token, key -> new ArrayList<>()).add(element);
        }
        for (var sheet : sheets) {
            String type = sheet.getAttribute("type"), media = sheet.getAttribute("media");
            if ((!type.isBlank() && !type.equalsIgnoreCase("text/css"))
                    || (!media.isBlank() && !media.equals("all") && !media.equals("screen"))) {
                compiler.reduced = true;
                continue;
            }
            compiler.sheet(compiler.source(sheet.getTextContent()));
        }
        for (var element : elements)
            if (element.hasAttribute("style")) {
                for (var declaration : compiler.declarations(comments(element.getAttribute("style")), false))
                    compiler.put(element, new Value(declaration, true, Selector.UNIVERSAL));
                element.removeAttribute("style");
            }
        for (var rule : compiler.rules)
            for (var element : compiler.candidates(rule.selector, elements))
                if (rule.selector.matches(element, compiler))
                    for (var declaration : rule.declarations)
                        compiler.put(element, new Value(declaration, false, rule.selector));
        for (var entry : compiler.winners.entrySet())
            for (var value : entry.getValue().values())
                entry.getKey().setAttribute(value.declaration.name, value.declaration.value);
        for (var sheet : sheets) sheet.getParentNode().removeChild(sheet);
        for (var element : elements) element.removeAttribute("class");
        return compiler.reduced;
    }
    private static void collect(Element element, List<Element> elements, List<Element> sheets) {
        elements.add(element);
        if (element.getLocalName().equals("style")) {
            sheets.add(element);
            return;
        }
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling())
            if (child instanceof Element e)
                collect(e, elements, sheets);
    }
    private void tick() {
        if (++work > MAX_WORK)
            throw new IllegalArgumentException("SVG CSS matching limit");
    }
    private List<Element> candidates(Selector selector, List<Element> all) {
        var term = selector.terms.getLast();
        if (!term.ids.isEmpty()) {
            var element = byId.get(term.ids.getFirst());
            return element == null ? List.of() : List.of(element);
        }
        List<Element> selected = term.tag.equals("*") ? all : byTag.getOrDefault(term.tag, List.of());
        for (String name : term.classes) {
            var bucket = byClass.getOrDefault(name, List.of());
            if (bucket.size() < selected.size())
                selected = bucket;
        }
        return selected;
    }
    private void put(Element element, Value value) {
        tick();
        var properties = winners.computeIfAbsent(element, key -> new LinkedHashMap<>());
        var old = properties.get(value.declaration.name);
        if (old == null || value.beats(old))
            properties.put(value.declaration.name, value);
    }
    /** Stylesheet AST is independently bounded; inline styles retain the existing whole-SVG budget. */
    private String source(String value) {
        sourceSize += value.length();
        if (sourceSize > MAX_SOURCE)
            throw new IllegalArgumentException("SVG CSS source limit");
        return comments(value);
    }
    private static String comments(String value) {
        var clean = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                clean.append(c).append(value.charAt(++i));
                continue;
            }
            if (quote != 0) {
                clean.append(c);
                if (c == quote)
                    quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                clean.append(c);
                continue;
            }
            if (c == '/' && i + 1 < value.length() && value.charAt(i + 1) == '*') {
                int end = value.indexOf("*/", i + 2);
                if (end < 0)
                    throw new IllegalArgumentException("SVG CSS syntax limit");
                clean.append(' ');
                i = end + 1;
            } else
                clean.append(c);
        }
        if (quote != 0)
            throw new IllegalArgumentException("SVG CSS syntax limit");
        return clean.toString();
    }
    private void sheet(String css) {
        int index = 0;
        while (index < css.length()) {
            while (index < css.length() && (Character.isWhitespace(css.charAt(index)) || css.charAt(index) == ';'))
                index++;
            if (index == css.length())
                break;
            int open = delimiter(css, index, "{;");
            if (open < 0) {
                reduced = true;
                break;
            }
            if (css.charAt(open) == ';') {
                reduced = true;
                index = open + 1;
                continue;
            }
            int close = closeBrace(css, open);
            String selector = css.substring(index, open).trim();
            if (selector.startsWith("@")) {
                reduced = true;
                index = close + 1;
                continue;
            }
            var declarations = declarations(css.substring(open + 1, close), true);
            for (String part : selector.split(",", -1)) {
                if (rules.size() >= MAX_SELECTORS)
                    throw new IllegalArgumentException("SVG CSS selector limit");
                var parsed = Selector.parse(part.trim());
                if (parsed == null) {
                    reduced = true;
                    continue;
                }
                rules.add(new Rule(parsed, declarations));
            }
            index = close + 1;
        }
    }
    private List<Declaration> declarations(String source, boolean stylesheet) {
        var result = new ArrayList<Declaration>();
        int index = 0;
        while (index < source.length()) {
            int end = delimiter(source, index, ";");
            if (end < 0)
                end = source.length();
            String entry = source.substring(index, end).trim();
            index = end + 1;
            if (entry.isBlank())
                continue;
            int colon = delimiter(entry, 0, ":");
            if (colon < 1) {
                reduced = true;
                continue;
            }
            String name = entry.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                   value = entry.substring(colon + 1).trim();
            var important = IMPORTANT.matcher(value);
            boolean priority = important.find();
            if (priority)
                value = value.substring(0, important.start()).trim();
            if (name.equals("font")) {
                font(value, priority, result, stylesheet);
                continue;
            }
            if (!NotebookStaticSvg.styleProperty(name)) {
                reduced = true;
                continue;
            }
            var local = LOCAL_URL.matcher(value);
            if (local.matches())
                value = "url(" + local.group(2) + ")";
            if (!NotebookStaticSvg.safeValue(name, value)) {
                reduced = true;
                continue;
            }
            add(result, name, value, priority, stylesheet);
        }
        return List.copyOf(result);
    }
    private void add(List<Declaration> result, String name, String value, boolean important, boolean stylesheet) {
        if (stylesheet && ++declarations > MAX_DECLARATIONS)
            throw new IllegalArgumentException("SVG CSS declaration limit");
        result.add(new Declaration(name, value, important, ++order));
    }
    private void font(String source, boolean important, List<Declaration> result, boolean stylesheet) {
        var match = SIZE.matcher(source);
        if (!match.find()) {
            reduced = true;
            return;
        }
        String prefix = source.substring(0, match.start()).trim(), size = match.group(1),
               family = match.group(2).trim(), style = "normal", weight = "normal";
        if (!NotebookStaticSvg.safeValue("font-size", size) || !NotebookStaticSvg.safeValue("font-family", family)) {
            reduced = true;
            return;
        }
        if (!prefix.isEmpty())
            for (String token : prefix.split("\\s+")) {
                if (token.equals("italic") || token.equals("oblique"))
                    style = token;
                else if (token.matches("bold|bolder|lighter|[1-9]00"))
                    weight = token;
                else if (!token.equals("normal")) {
                    reduced = true;
                    return;
                }
            }
        add(result, "font-style", style, important, stylesheet);
        add(result, "font-weight", weight, important, stylesheet);
        add(result, "font-size", size, important, stylesheet);
        add(result, "font-family", family, important, stylesheet);
    }
    private static int delimiter(String source, int from, String targets) {
        char quote = 0;
        int parentheses = 0;
        for (int i = from; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (quote != 0) {
                if (c == quote)
                    quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '(') {
                if (++parentheses > 8)
                    throw new IllegalArgumentException("SVG CSS syntax limit");
                continue;
            }
            if (c == ')') {
                if (--parentheses < 0)
                    throw new IllegalArgumentException("SVG CSS syntax limit");
                continue;
            }
            if (parentheses == 0 && targets.indexOf(c) >= 0)
                return i;
        }
        if (quote != 0 || parentheses != 0)
            throw new IllegalArgumentException("SVG CSS syntax limit");
        return -1;
    }
    private static int closeBrace(String source, int open) {
        char quote = 0;
        int depth = 1;
        for (int i = open + 1; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (quote != 0) {
                if (c == quote)
                    quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '{' && ++depth > 16)
                throw new IllegalArgumentException("SVG CSS syntax limit");
            if (c == '}' && --depth == 0)
                return i;
        }
        throw new IllegalArgumentException("SVG CSS syntax limit");
    }
    private static Element parent(Element element) {
        return element.getParentNode() instanceof Element e ? e : null;
    }
    private static Element sibling(Element element, boolean before) {
        for (Node n = before ? element.getPreviousSibling() : element.getNextSibling(); n != null;
                n = before ? n.getPreviousSibling() : n.getNextSibling())
            if (n instanceof Element e)
                return e;
        return null;
    }
    private record Simple(String tag, List<String> ids, List<String> classes, List<String> pseudo) {
        static Simple parse(String source) {
            if (source.isEmpty())
                return null;
            int index = 0;
            String tag = "*";
            var ids = new ArrayList<String>();
            var classes = new ArrayList<String>();
            var pseudo = new ArrayList<String>();
            if (source.charAt(0) == '*')
                index = 1;
            else if (source.charAt(0) != '.' && source.charAt(0) != '#' && source.charAt(0) != ':') {
                var m = NAME.matcher(source);
                if (!m.lookingAt())
                    return null;
                tag = m.group();
                index = m.end();
            }
            while (index < source.length()) {
                char kind = source.charAt(index++);
                if (kind == '.' || kind == '#') {
                    var m = NAME.matcher(source);
                    m.region(index, source.length());
                    if (!m.lookingAt())
                        return null;
                    (kind == '.' ? classes : ids).add(m.group());
                    index = m.end();
                } else if (kind == ':') {
                    int end = index;
                    while (end < source.length()
                            && (Character.isLetter(source.charAt(end)) || source.charAt(end) == '-'))
                        end++;
                    String name = source.substring(index, end);
                    index = end;
                    if (name.equals("nth-child")) {
                        if (index >= source.length() || source.charAt(index) != '(')
                            return null;
                        int close = source.indexOf(')', index);
                        if (close < 0)
                            return null;
                        String number = source.substring(index + 1, close);
                        if (!number.matches("[0-9]{1,5}"))
                            return null;
                        pseudo.add("nth-child:" + number);
                        index = close + 1;
                    } else if (Set.of("root", "first-child", "last-child", "only-child").contains(name))
                        pseudo.add(name);
                    else
                        return null;
                } else
                    return null;
                if (ids.size() + classes.size() + pseudo.size() > 64)
                    return null;
            }
            return new Simple(tag, List.copyOf(ids), List.copyOf(classes), List.copyOf(pseudo));
        }
        boolean matches(Element element, NotebookSvgStyles budget) {
            budget.tick();
            if (!tag.equals("*") && !tag.equals(element.getLocalName()))
                return false;
            for (String id : ids) {
                budget.tick();
                if (!id.equals(element.getAttribute("id")))
                    return false;
            }
            if (!classes.isEmpty()) {
                Set<String> actual = budget.classTokens.getOrDefault(element, Set.of());
                for (String name : classes) {
                    budget.tick();
                    if (!actual.contains(name))
                        return false;
                }
            }
            for (String name : pseudo) {
                budget.tick();
                switch (name) {
                    case "root" -> {
                        if (parent(element) != null)
                            return false;
                    }
                    case "first-child" -> {
                        if (sibling(element, true) != null)
                            return false;
                    }
                    case "last-child" -> {
                        if (sibling(element, false) != null)
                            return false;
                    }
                    case "only-child" -> {
                        if (sibling(element, true) != null || sibling(element, false) != null)
                            return false;
                    }
                    default -> {
                        int position = 1;
                        for (Element previous = sibling(element, true); previous != null;
                                previous = sibling(previous, true)) {
                            budget.tick();
                            position++;
                        }
                        if (position != Integer.parseInt(name.substring(10)))
                            return false;
                    }
                }
            }
            return true;
        }
    }
    private record Selector(List<Simple> terms, List<Character> links, int ids, int classes, int types) {
        static final Selector UNIVERSAL =
                new Selector(List.of(new Simple("*", List.of(), List.of(), List.of())), List.of(), 0, 0, 0);
        static Selector parse(String source) {
            if (source.length() > 256 || !source.matches("[-A-Za-z0-9_.*#:>+~() \\t\\n\\r]+"))
                return null;
            var terms = new ArrayList<Simple>();
            var links = new ArrayList<Character>();
            Character pending = null;
            int ids = 0, classes = 0, types = 0;
            var tokens = Pattern.compile("[>+~]|[^\\s>+~]+").matcher(source);
            while (tokens.find()) {
                String token = tokens.group();
                if (token.length() == 1 && ">+~".contains(token)) {
                    if (terms.isEmpty() || pending != null)
                        return null;
                    pending = token.charAt(0);
                    continue;
                }
                Simple term = Simple.parse(token);
                if (term == null || terms.size() >= 8)
                    return null;
                if (!terms.isEmpty())
                    links.add(pending == null ? ' ' : pending);
                pending = null;
                terms.add(term);
                ids += term.ids.size();
                classes += term.classes.size() + term.pseudo.size();
                if (!term.tag.equals("*"))
                    types++;
            }
            return terms.isEmpty() || pending != null
                    ? null
                    : new Selector(List.copyOf(terms), List.copyOf(links), ids, classes, types);
        }
        boolean matches(Element element, NotebookSvgStyles budget) {
            return matches(element, terms.size() - 1, budget);
        }
        private boolean matches(Element element, int index, NotebookSvgStyles budget) {
            if (element == null || !terms.get(index).matches(element, budget))
                return false;
            if (index == 0)
                return true;
            switch (links.get(index - 1)) {
                case '>' -> {
                    return matches(parent(element), index - 1, budget);
                }
                case '+' -> {
                    return matches(sibling(element, true), index - 1, budget);
                }
                case '~' -> {
                    for (Element previous = sibling(element, true); previous != null;
                            previous = sibling(previous, true))
                        if (matches(previous, index - 1, budget))
                            return true;
                }
                default -> {
                    for (Element ancestor = parent(element); ancestor != null; ancestor = parent(ancestor))
                        if (matches(ancestor, index - 1, budget))
                            return true;
                }
            }
            return false;
        }
    }
}
