package org.openkaryon.karyoforge.biology.variant;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.DoublePredicate;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Bounded filter syntax and typed predicates; dataset-sized results live in owned disk masks. */
public final class VariantFilter {
    public static final int MAX_BYTES = 65_536, MAX_TOKENS = 4096, MAX_DEPTH = 64, MAX_VALUES = 1024;
    public static final class SyntaxError extends Exception {
        private final int position;
        SyntaxError(String message, int position) {super(message);this.position = position;}
        public int position() {return position;}
    }
    sealed interface Node permits All, Any, Not, Test {}
    record All(List<Node> parts) implements Node {}
    record Any(List<Node> parts) implements Node {}
    record Not(Node part) implements Node {}
    record Test(String column, String operator, List<String> values, int position) implements Node {}
    public static final class Expression {
        private final String text;private final Node root;
        private Expression(String text, Node root) {this.text = text;this.root = root;}
        public String text() {return text;}
    }
    record Condition(int column, DoublePredicate number, Predicate<String> text) {}
    record Plan(Node root, IdentityHashMap<Test, Condition> conditions) {}
    private enum Type { WORD, STRING, SYMBOL, END }
    private record Token(String text, Type type, int position) {}
    private static final Set<String> OPERATORS = Set.of("=", "==", "!=", "<", "<=", ">", ">=", "~", "!~");
    private final List<Token> tokens;private int next, depth;
    private VariantFilter(List<Token> tokens) {this.tokens = tokens;}
    public static Expression parse(String text) throws SyntaxError {
        if (text == null) text = "";
        if (text.length() > MAX_BYTES || !StandardCharsets.UTF_8.newEncoder().canEncode(text) || text.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) throw new SyntaxError("A variant filter must be valid UTF-8 within 64 KiB.", 0);
        if (text.isBlank()) return new Expression(text, null);
        var parser = new VariantFilter(tokens(text));Node root = parser.any();Token rest = parser.peek();
        if (rest.type() != Type.END) throw new SyntaxError("Unexpected \"" + rest.text() + "\". Join conditions with and / or.", rest.position());
        return new Expression(text, root);
    }
    public static Set<String> columns(Expression expression) {var names = new LinkedHashSet<String>();collect(expression.root, names);return java.util.Collections.unmodifiableSet(names);}
    private static void collect(Node node, Set<String> names) {
        if (node instanceof All all) all.parts().forEach(part -> collect(part, names));
        else if (node instanceof Any any) any.parts().forEach(part -> collect(part, names));
        else if (node instanceof Not not) collect(not.part(), names);else if (node instanceof Test test) names.add(test.column());
    }
    public static void check(Expression expression, VariantSchema schema) throws SyntaxError {prepare(expression, schema);}
    /** Call inside the owned variant worker; only a complete, source-checked selection is retained. */
    public static VariantSelection select(String text, VariantStore store, long writeBudget, Runnable cancellation) throws IOException, SyntaxError {
        return select(text, store, writeBudget, null, cancellation);
    }
    static VariantSelection select(String text, VariantStore store, long writeBudget, java.util.UUID id, Runnable cancellation) throws IOException, SyntaxError {
        cancellation.run();var expression = parse(text);var plan = prepare(expression, store.schema());
        try (var workspace = new VariantMasks.Workspace(store, writeBudget, cancellation)) {
            var mask = evaluate(plan.root(), plan, workspace, VariantMasks.Mask.constant(store.rows(), true));cancellation.run();store.checkUnchanged();return VariantSelection.retain(workspace, mask, expression.text(), id);
        }
    }
    private static VariantMasks.Mask evaluate(Node node, Plan plan, VariantMasks.Workspace workspace, VariantMasks.Mask domain) throws IOException {
        workspace.cancellation.run();if (node == null) return domain;
        if (node instanceof Test test) return test(plan.conditions().get(test), workspace, domain);
        if (node instanceof All all) {
            var ordered = new ArrayList<>(all.parts());ordered.sort(java.util.Comparator.comparing(part -> slow(part, plan, workspace.store)));var result = domain;
            for (var part : ordered) {var previous = result;result = evaluate(part, plan, workspace, previous);if (previous != domain && previous != result) workspace.release(previous);if (result.matches() == 0) break;}return result;
        }
        if (node instanceof Any any) {
            var result = VariantMasks.Mask.constant(domain.rows(), false);
            for (var part : any.parts()) {
                var remaining = merge(domain, result, false, workspace);if (remaining.matches() == 0) {workspace.release(remaining);break;}
                var child = evaluate(part, plan, workspace, remaining);var combined = merge(result, child, true, workspace);
                if (remaining != child) workspace.release(remaining);workspace.release(child);workspace.release(result);result = combined;
            }return result;
        }
        var child = evaluate(((Not) node).part(), plan, workspace, domain);var result = merge(domain, child, false, workspace);if (child != domain) workspace.release(child);return result;
    }
    private static boolean slow(Node node, Plan plan, VariantStore store) {
        if (node instanceof Test test) return !store.indexed(plan.conditions().get(test).column());
        if (node instanceof Not not) return slow(not.part(), plan, store);
        var parts = node instanceof All all ? all.parts() : ((Any) node).parts();return parts.stream().anyMatch(part -> slow(part, plan, store));
    }
    private static VariantMasks.Mask merge(VariantMasks.Mask left, VariantMasks.Mask right, boolean union, VariantMasks.Workspace workspace) throws IOException {
        try (var a = workspace.cursor(left);var b = workspace.cursor(right);var writer = workspace.writer()) {
            for (int row = 0; row < left.rows(); row++) {boolean first = a.next(), second = b.next();writer.add(union ? first || second : first && !second);}a.finish();b.finish();return writer.finish();
        }
    }
    private static VariantMasks.Mask test(Condition condition, VariantMasks.Workspace workspace, VariantMasks.Mask domain) throws IOException {
        var store = workspace.store;
        try (var cursor = workspace.cursor(domain);var writer = workspace.writer()) {
            if (condition.number() != null) store.numbers(condition.column(), (row, value) -> {boolean selected = cursor.next();writer.add(selected && condition.number().test(value));}, workspace.cancellation);
            else if (store.indexed(condition.column())) {
                var dictionary = store.dictionary(condition.column());boolean[] accepted = new boolean[dictionary.size()];
                for (int index = 0; index < accepted.length; index++) {workspace.cancellation.run();accepted[index] = condition.text().test(dictionary.get(index));}boolean missing = condition.text().test(null);
                store.codes(condition.column(), (row, code) -> {boolean selected = cursor.next();writer.add(selected && (code < 0 ? missing : accepted[code]));}, workspace.cancellation);
            } else for (int row = 0; row < store.rows(); row++) {if ((row & 1023) == 0) workspace.cancellation.run();boolean selected = cursor.next();writer.add(selected && condition.text().test(store.value(row, condition.column(), workspace.cancellation)));}
            cursor.finish();return writer.finish();
        }
    }
    static Plan prepare(Expression expression, VariantSchema schema) throws SyntaxError {var conditions = new IdentityHashMap<Test, Condition>();prepare(expression.root, schema, conditions);return new Plan(expression.root, conditions);}
    private static void prepare(Node node, VariantSchema schema, IdentityHashMap<Test, Condition> conditions) throws SyntaxError {
        if (node instanceof All all) {for (var part : all.parts()) prepare(part, schema, conditions);}
        else if (node instanceof Any any) {for (var part : any.parts()) prepare(part, schema, conditions);}
        else if (node instanceof Not not) prepare(not.part(), schema, conditions);
        else if (node instanceof Test test) {
            int column = column(schema, test);String name = schema.columns().get(column).name(), operator = test.operator();boolean numeric = schema.columns().get(column).kind() == VariantSchema.Kind.NUMBER;
            if (Set.of("<", "<=", ">", ">=").contains(operator) && !numeric) throw new SyntaxError(name + " is text; use =, in, contains or ~ with it.", test.position());
            if (numeric && Set.of("contains", "not contains", "~", "!~").contains(operator)) throw new SyntaxError(name + " is a number; compare it with <, <=, >, >= or =.", test.position());
            if (numeric) {
                double[] targets = new double[test.values().size()];for (int index = 0; index < targets.length; index++) targets[index] = number(test, test.values().get(index));
                DoublePredicate predicate = switch (operator) {
                    case "is missing" -> Double::isNaN;case "is present" -> value -> !Double.isNaN(value);
                    default -> value -> !Double.isNaN(value) && compare(operator, value, targets);
                };conditions.put(test, new Condition(column, predicate, null));
            } else conditions.put(test, new Condition(column, null, text(test, name)));
        }
    }
    private static boolean compare(String operator, double value, double[] targets) {
        return switch (operator) {
            case "<" -> value < targets[0];case "<=" -> value <= targets[0];case ">" -> value > targets[0];case ">=" -> value >= targets[0];
            case "!=", "not in" -> {for (double target : targets) if (value == target) yield false;yield true;}
            default -> {for (double target : targets) if (value == target) yield true;yield false;}
        };
    }
    private static Predicate<String> text(Test test, String column) throws SyntaxError {
        var wanted = new java.util.HashSet<String>();for (String value : test.values()) wanted.add(VariantValues.normalized(value));String separators = VariantValues.separators(column);
        return switch (test.operator()) {
            case "is missing" -> VariantValues::missing;case "is present" -> value -> !VariantValues.missing(value);
            case "=", "==", "in" -> value -> terms(value, separators, wanted);
            case "!=", "not in" -> value -> !VariantValues.missing(value) && !terms(value, separators, wanted);
            case "contains", "not contains" -> {String part = VariantValues.normalized(test.values().getFirst());boolean negated = test.operator().startsWith("not");yield value -> !VariantValues.missing(value) && (VariantValues.normalized(value).contains(part) != negated);}
            case "~", "!~" -> {
                Pattern regex;try {regex = Pattern.compile(test.values().getFirst(), Pattern.CASE_INSENSITIVE);}catch (PatternSyntaxException invalid) {throw new SyntaxError("Invalid regular expression: " + invalid.getDescription() + ".", test.position());}
                boolean negated = test.operator().equals("!~");yield value -> !VariantValues.missing(value) && (regex.matcher(value).find() != negated);
            }
            default -> throw new SyntaxError("Unsupported comparison " + test.operator() + ".", test.position());
        };
    }
    private static boolean terms(String value, String separators, Set<String> wanted) {
        if (VariantValues.missing(value)) return false;if (wanted.contains(VariantValues.normalized(value))) return true;
        // Walk terms directly: a long cell never allocates a collection of all its terms.
        for (int start = 0, end = 0; end <= value.length(); end++) {
            if (end < value.length() && separators.indexOf(value.charAt(end)) < 0) continue;
            String term = value.substring(start, end).trim();start = end + 1;if (!VariantValues.missing(term) && wanted.contains(VariantValues.normalized(term))) return true;
        }return false;
    }
    private static double number(Test test, String value) throws SyntaxError {
        try {return Double.parseDouble(value);}catch (NumberFormatException invalid) {throw new SyntaxError(test.column() + " holds numbers, but \"" + value + "\" is not a number.", test.position());}
    }
    static int columnIndex(String name, java.util.function.ToIntFunction<String> lookup) {
        int index = lookup.applyAsInt(name);if (index < 0 && name.regionMatches(true, 0, "INFO/", 0, 5)) index = lookup.applyAsInt(name.substring(5));if (index < 0) index = lookup.applyAsInt("INFO/" + name);return index;
    }
    private static int column(VariantSchema schema, Test test) throws SyntaxError {
        String name = test.column();int index = columnIndex(name, schema::indexOf);if (index >= 0) return index;
        String lower = name.toLowerCase(Locale.ROOT);var similar = schema.columns().stream().map(VariantSchema.Column::name).filter(candidate -> candidate.toLowerCase(Locale.ROOT).contains(lower) || lower.contains(candidate.toLowerCase(Locale.ROOT))).limit(5).toList();
        throw new SyntaxError("This file has no column " + name + "." + (similar.isEmpty() ? "" : " Similar: " + String.join(", ", similar) + "."), test.position());
    }
    private Node any() throws SyntaxError {var parts = new ArrayList<Node>();parts.add(all());while (keyword("or") || symbol("||") || symbol("|")) {next++;parts.add(all());}return parts.size() == 1 ? parts.getFirst() : new Any(List.copyOf(parts));}
    private Node all() throws SyntaxError {var parts = new ArrayList<Node>();parts.add(not());while (keyword("and") || symbol("&&") || symbol("&")) {next++;parts.add(not());}return parts.size() == 1 ? parts.getFirst() : new All(List.copyOf(parts));}
    private Node not() throws SyntaxError {
        if (++depth > MAX_DEPTH) throw new SyntaxError("Variant filter nesting exceeds 64 levels.", peek().position());
        try {
            if (keyword("not") || symbol("!")) {next++;return new Not(not());}
            if (symbol("(")) {next++;Node inner = any();expect(")", "Close the bracket with ).");return inner;}return test();
        } finally {depth--;}
    }
    private Node test() throws SyntaxError {
        Token field = peek();if (field.type() != Type.WORD) throw new SyntaxError(field.type() == Type.END ? "The filter ends too early; a condition is missing." : "Expected a column name, not \"" + field.text() + "\".", field.position());next++;
        Token operator = peek();if (operator.type() == Type.SYMBOL && OPERATORS.contains(operator.text())) {next++;return new Test(field.text(), operator.text(), List.of(value()), field.position());}
        if (keyword("in")) {next++;return new Test(field.text(), "in", list(), field.position());}
        if (keyword("contains")) {next++;return new Test(field.text(), "contains", List.of(value()), field.position());}
        if (keyword("not")) {
            next++;if (keyword("in")) {next++;return new Test(field.text(), "not in", list(), field.position());}if (keyword("contains")) {next++;return new Test(field.text(), "not contains", List.of(value()), field.position());}throw new SyntaxError("After not, write in (…) or contains.", peek().position());
        }
        if (keyword("is")) {
            next++;boolean negated = keyword("not");if (negated) next++;
            if (keyword("missing") || keyword("empty")) {next++;return new Test(field.text(), negated ? "is present" : "is missing", List.of(), field.position());}
            if (keyword("present")) {next++;return new Test(field.text(), negated ? "is missing" : "is present", List.of(), field.position());}throw new SyntaxError("After is, write missing or present.", peek().position());
        }throw new SyntaxError("After " + field.text() + ", write a comparison: =, !=, <, <=, >, >=, in, contains, ~ or is missing.", operator.position());
    }
    private List<String> list() throws SyntaxError {
        expect("(", "Write the values in brackets: in (A, B).");var values = new ArrayList<String>();values.add(value());
        while (symbol(",")) {next++;if (values.size() == MAX_VALUES) throw new SyntaxError("A variant comparison list exceeds 1024 values.", peek().position());values.add(value());}expect(")", "Close the list with ).");return List.copyOf(values);
    }
    private String value() throws SyntaxError {var token = peek();if (token.type() != Type.WORD && token.type() != Type.STRING) throw new SyntaxError(token.type() == Type.END ? "A value is missing at the end." : "Expected a value, not \"" + token.text() + "\".", token.position());next++;return token.text();}
    private void expect(String symbol, String message) throws SyntaxError {if (!symbol(symbol)) throw new SyntaxError(message, peek().position());next++;}
    private Token peek() {return tokens.get(next);}
    private boolean keyword(String text) {return peek().type() == Type.WORD && peek().text().equalsIgnoreCase(text);}
    private boolean symbol(String text) {return peek().type() == Type.SYMBOL && peek().text().equals(text);}
    private static List<Token> tokens(String text) throws SyntaxError {
        var tokens = new ArrayList<Token>();int index = 0;
        while (index < text.length()) {
            char current = text.charAt(index);if (Character.isWhitespace(current)) {index++;continue;}int start = index;
            if (tokens.size() == MAX_TOKENS) throw new SyntaxError("A variant filter exceeds 4096 tokens.", start);
            if (current == '"' || current == '\'' || current == '`') {
                var value = new StringBuilder();index++;while (index < text.length() && text.charAt(index) != current) {if (text.charAt(index) == '\\' && index + 1 < text.length()) index++;value.append(text.charAt(index++));}
                if (index >= text.length()) throw new SyntaxError("Close the quote " + current + " that starts here.", start);index++;tokens.add(new Token(value.toString(), current == '`' ? Type.WORD : Type.STRING, start));continue;
            }
            String two = index + 1 < text.length() ? text.substring(index, index + 2) : "";
            if (Set.of("==", "!=", "<=", ">=", "!~", "&&", "||").contains(two)) {tokens.add(new Token(two, Type.SYMBOL, start));index += 2;continue;}
            if ("()=<>~!&|,".indexOf(current) >= 0) {tokens.add(new Token(String.valueOf(current), Type.SYMBOL, start));index++;continue;}
            while (index < text.length() && !Character.isWhitespace(text.charAt(index)) && "()=<>~!&|,\"'`".indexOf(text.charAt(index)) < 0) index++;tokens.add(new Token(text.substring(start, index), Type.WORD, start));
        }tokens.add(new Token("", Type.END, text.length()));return List.copyOf(tokens);
    }
}
