package dev.karadurmus.queryxray.condition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A small recursive-descent parser for deparsed expressions. PostgreSQL prints them fully parenthesised, so
 * operator precedence barely matters; anything unexpected makes the whole expression unknown, never wrong.
 */
public final class ConditionParser {

    private static final Pattern TOKEN = Pattern.compile(
            "\\s*(?:(?<string>E'(?:[^'\\\\]|''|\\\\.)*'|'(?:[^']|'')*')|(?<quoted>\"(?:[^\"]|\"\")*\")|(?<number>\\d+(?:\\.\\d+)?)"
                    + "|(?<word>[A-Za-z_][A-Za-z0-9_$]*)|(?<symbol>::|<>|<=|>=|!=|!~~\\*|!~~|~~\\*|~~|!~\\*|!~|~\\*|\\|\\||@>|<@|->>|->|&&|\\$\\d+|[-+*/%=<>~(),.\\[\\]^@#&|?!]))");

    private static final Set<String> COMPARISONS = Set.of("=", "<>", "<", ">", "<=", ">=", "~~", "~~*", "!~~", "!~~*",
            "~", "~*", "!~", "!~*", "@>", "<@", "&&");
    private static final Set<String> ARITHMETIC = Set.of("+", "-", "*", "/", "%", "||", "->", "->>", "^");
    /** Words that continue a multi-word type name after "::". */
    private static final Set<String> TYPE_WORDS = Set.of("with", "without", "time", "zone", "precision", "varying");

    private record Token(String kind, String text) {
    }

    private static final class Unsupported extends RuntimeException {
        Unsupported() {
            super(null, null, false, false);
        }
    }

    private final List<Token> tokens;
    private int next;

    private ConditionParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static Optional<Expr> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            ConditionParser parser = new ConditionParser(tokenize(text));
            Expr expression = parser.or();
            return parser.next == parser.tokens.size() ? Optional.of(expression) : Optional.empty();
        } catch (Unsupported e) {
            return Optional.empty();
        }
    }

    /** The top-level AND terms; a condition that cannot be parsed yields none. */
    public static List<Expr> conjuncts(String text) {
        return parse(text).map(e -> e instanceof Expr.And and ? and.terms() : List.of(e)).orElse(List.of());
    }

    private static List<Token> tokenize(String text) {
        List<Token> tokens = new ArrayList<>();
        Matcher matcher = TOKEN.matcher(text);
        int end = 0;
        while (end < text.length() && matcher.find(end) && matcher.start() == end) {
            for (String kind : new String[] { "string", "quoted", "number", "word", "symbol" }) {
                String value = matcher.group(kind);
                if (value != null) {
                    tokens.add(new Token(kind, value));
                    break;
                }
            }
            end = matcher.end();
        }
        if (!text.substring(end).isBlank()) {
            throw new Unsupported();
        }
        return tokens;
    }

    private Expr or() {
        List<Expr> terms = new ArrayList<>(List.of(and()));
        while (accept("OR")) {
            terms.add(and());
        }
        return terms.size() == 1 ? terms.getFirst() : new Expr.Or(List.copyOf(terms));
    }

    private Expr and() {
        List<Expr> terms = new ArrayList<>(List.of(not()));
        while (accept("AND")) {
            terms.add(not());
        }
        // Nested ANDs are the same conjunction.
        return terms.size() == 1 ? terms.getFirst()
                : new Expr.And(terms.stream()
                        .flatMap(t -> t instanceof Expr.And a ? a.terms().stream() : Stream.of(t))
                        .toList());
    }

    private Expr not() {
        return accept("NOT") ? new Expr.Not(not()) : predicate();
    }

    private Expr predicate() {
        Expr left = operand();
        if (accept("IS")) {
            boolean negated = accept("NOT");
            if (!accept("NULL")) {
                throw new Unsupported();
            }
            return new Expr.IsNull(left, negated);
        }
        String operator = peek();
        if (operator != null && COMPARISONS.contains(operator)) {
            next++;
            if (accept("ANY") || accept("ALL")) {
                boolean all = tokens.get(next - 1).text().equals("ALL");
                expect("(");
                Expr array = or();
                expect(")");
                return all ? new Expr.Opaque(left.sql() + " " + operator + " ALL")
                        : new Expr.AnyOf(left, operator, array);
            }
            return new Expr.Binary(operator, left, operand());
        }
        return left;
    }

    private Expr operand() {
        Expr left = postfix();
        while (peek() != null && ARITHMETIC.contains(peek())) {
            String operator = tokens.get(next++).text();
            left = new Expr.Binary(operator, left, postfix());
        }
        return left;
    }

    private Expr postfix() {
        Expr expression = primary();
        while (accept("::")) {
            expression = new Expr.Cast(expression, typeName());
        }
        return expression;
    }

    private String typeName() {
        StringBuilder type = new StringBuilder(word());
        while (peek() != null && TYPE_WORDS.contains(peek())) {
            type.append(' ').append(tokens.get(next++).text());
        }
        if (accept("(")) {
            type.append('(').append(take().text());
            while (accept(",")) {
                type.append(',').append(take().text());
            }
            expect(")");
            type.append(')');
            // "timestamp(3) without time zone"
            while (peek() != null && TYPE_WORDS.contains(peek())) {
                type.append(' ').append(tokens.get(next++).text());
            }
        }
        while (accept("[")) {
            expect("]");
            type.append("[]");
        }
        return type.toString();
    }

    private Expr primary() {
        Token token = take();
        if (token.text().equals("(")) {
            Expr inner = or();
            expect(")");
            // "(InitPlan 1).col1"
            if (accept(".")) {
                return new Expr.Opaque(inner.sql() + "." + take().text());
            }
            return inner;
        }
        if (token.kind().equals("string") || token.kind().equals("number")) {
            return new Expr.Literal(token.text());
        }
        if (token.text().equals("-")) {
            return new Expr.Literal("-" + take().text());
        }
        if (token.text().startsWith("$")) {
            return new Expr.Opaque(token.text());
        }
        if (token.kind().equals("word") || token.kind().equals("quoted")) {
            return reference(token);
        }
        throw new Unsupported();
    }

    private Expr reference(Token token) {
        String word = token.text();
        if (word.equals("true") || word.equals("false") || word.equals("NULL") || word.equals("CURRENT_DATE")
                || word.equals("CURRENT_TIMESTAMP")) {
            return new Expr.Literal(word);
        }
        if (word.equals("InitPlan") || word.equals("SubPlan") || word.equals("hashed")) {
            StringBuilder text = new StringBuilder(word);
            while (peek() != null && !peek().equals(")")) {
                text.append(' ').append(take().text());
            }
            return new Expr.Opaque(text.toString());
        }
        if (word.equals("EXTRACT")) {
            expect("(");
            Token field = take();
            if (!field.kind().equals("word") || !accept("FROM")) {
                throw new Unsupported();
            }
            Expr source = or();
            expect(")");
            return new Expr.Extract(field.text(), source);
        }
        if (accept("(")) {
            List<Expr> arguments = new ArrayList<>();
            if (!accept(")")) {
                do {
                    arguments.add(peek().equals("*") ? new Expr.Opaque(take().text()) : or());
                } while (accept(","));
                expect(")");
            }
            return new Expr.Call(word, List.copyOf(arguments));
        }
        if (accept(".")) {
            return new Expr.Column(unquote(word), unquote(take().text()));
        }
        return new Expr.Column(null, unquote(word));
    }

    private static String unquote(String name) {
        return name.startsWith("\"") ? name.substring(1, name.length() - 1).replace("\"\"", "\"") : name;
    }

    private String peek() {
        return next < tokens.size() ? tokens.get(next).text() : null;
    }

    private Token take() {
        if (next >= tokens.size()) {
            throw new Unsupported();
        }
        return tokens.get(next++);
    }

    private String word() {
        Token token = take();
        if (!token.kind().equals("word") && !token.kind().equals("quoted")) {
            throw new Unsupported();
        }
        return token.text();
    }

    private boolean accept(String symbol) {
        if (symbol.equals(peek())) {
            next++;
            return true;
        }
        return false;
    }

    private void expect(String symbol) {
        if (!accept(symbol)) {
            throw new Unsupported();
        }
    }
}
