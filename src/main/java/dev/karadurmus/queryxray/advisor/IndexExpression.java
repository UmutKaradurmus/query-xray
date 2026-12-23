package dev.karadurmus.queryxray.advisor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import dev.karadurmus.queryxray.condition.Expr;
import dev.karadurmus.queryxray.condition.Identifiers;

/**
 * An expression that may appear in {@code CREATE INDEX}.
 *
 * <p>Text read from a plan is never copied into a definition: it is parsed, checked and written out again from
 * this closed set of nodes. The only free strings are column names, which are quoted, and literal values,
 * which are quoted here or must be plain numbers. Casts, functions, operators and EXTRACT fields are enums.
 * What does not fit has no representation, so it cannot become part of a statement.
 */
public sealed interface IndexExpression {

    String sql();

    record Column(String name) implements IndexExpression {

        public Column {
            Objects.requireNonNull(name);
        }

        @Override
        public String sql() {
            return Identifiers.quote(name);
        }
    }

    /** A string constant, held decoded. */
    record Text(String value) implements IndexExpression {

        static final int MAX_LENGTH = 200;

        public Text {
            if (value.length() > MAX_LENGTH || value.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Unsupported string constant");
            }
        }

        /** With standard_conforming_strings on (set on every session) only the quote needs doubling. */
        @Override
        public String sql() {
            return "'" + value.replace("'", "''") + "'";
        }
    }

    record Numeric(String digits) implements IndexExpression {

        private static final Pattern NUMBER = Pattern.compile("-?[0-9]{1,30}(\\.[0-9]{1,30})?");

        public Numeric {
            if (!NUMBER.matcher(digits).matches()) {
                throw new IllegalArgumentException("Not a number");
            }
        }

        /** Parenthesised when negative, so that two minus signs never meet and start a comment. */
        @Override
        public String sql() {
            return digits.startsWith("-") ? "(" + digits + ")" : digits;
        }
    }

    record Bool(boolean value) implements IndexExpression {

        @Override
        public String sql() {
            return Boolean.toString(value);
        }
    }

    enum Type {
        TEXT("text"), DATE("date"), TIMESTAMP("timestamp without time zone"),
        TIMESTAMPTZ("timestamp with time zone"), SMALLINT("smallint"), INTEGER("integer"), BIGINT("bigint"),
        NUMERIC("numeric"), REAL("real"), DOUBLE("double precision"), BOOLEAN("boolean");

        final String sql;

        Type(String sql) {
            this.sql = sql;
        }
    }

    record Cast(IndexExpression operand, Type type) implements IndexExpression {

        @Override
        public String sql() {
            boolean atom = operand instanceof Column || operand instanceof Text
                    || operand instanceof Numeric || operand instanceof Bool;
            return (atom ? operand.sql() : "(" + operand.sql() + ")") + "::" + type.sql;
        }
    }

    /**
     * Functions of pg_catalog that have an immutable form. PostgreSQL itself refuses the other forms of the
     * same name (date_trunc on timestamp with time zone, for one) in an index.
     */
    enum Func {
        LOWER("lower"), UPPER("upper"), LENGTH("length"), CHAR_LENGTH("char_length"), BTRIM("btrim"),
        LTRIM("ltrim"), RTRIM("rtrim"), MD5("md5"), SUBSTR("substr"), ABS("abs"), ROUND("round"),
        FLOOR("floor"), CEIL("ceil"), DATE_PART("date_part"), DATE_TRUNC("date_trunc");

        final String sql;

        Func(String sql) {
            this.sql = sql;
        }
    }

    record Call(Func function, List<IndexExpression> arguments) implements IndexExpression {

        public Call {
            arguments = List.copyOf(arguments);
        }

        @Override
        public String sql() {
            return function.sql
                    + arguments.stream().map(IndexExpression::sql).collect(Collectors.joining(", ", "(", ")"));
        }
    }

    enum Field {
        CENTURY, DAY, DECADE, DOW, DOY, EPOCH, HOUR, ISODOW, ISOYEAR, JULIAN, MICROSECONDS, MILLENNIUM,
        MILLISECONDS, MINUTE, MONTH, QUARTER, SECOND, WEEK, YEAR
    }

    record Extract(Field field, IndexExpression source) implements IndexExpression {

        @Override
        public String sql() {
            return "EXTRACT(" + field.name().toLowerCase(java.util.Locale.ROOT) + " FROM " + source.sql() + ")";
        }
    }

    enum Operator {
        PLUS("+"), MINUS("-"), TIMES("*"), DIVIDE("/"), MODULO("%"), CONCAT("||");

        final String sql;

        Operator(String sql) {
            this.sql = sql;
        }
    }

    record Binary(Operator operator, IndexExpression left, IndexExpression right) implements IndexExpression {

        @Override
        public String sql() {
            return "(" + left.sql() + " " + operator.sql + " " + right.sql() + ")";
        }
    }

    /**
     * The checked form of a parsed expression, or nothing if any part of it is not on the lists above.
     *
     * @param column the catalog name of a column reference, empty if the table has no such column
     */
    static Optional<IndexExpression> from(Expr expression, Function<Expr.Column, Optional<String>> column) {
        return Optional.ofNullable(convert(expression, column, 0));
    }

    /** A constant, possibly with casts: what a partial index may compare a column with. */
    static Optional<IndexExpression> constant(Expr expression) {
        return from(expression, reference -> Optional.empty());
    }

    private static IndexExpression convert(Expr expression, Function<Expr.Column, Optional<String>> column,
            int depth) {
        if (depth > 8) {
            return null;
        }
        return switch (expression) {
            case Expr.Column reference -> column.apply(reference).<IndexExpression>map(Column::new).orElse(null);
            case Expr.Literal literal -> literal(literal.text());
            case Expr.Cast cast -> {
                Type type = Arrays.stream(Type.values()).filter(t -> t.sql.equals(cast.type())).findFirst()
                        .orElse(null);
                IndexExpression operand = convert(cast.operand(), column, depth + 1);
                yield type == null || operand == null ? null : new Cast(operand, type);
            }
            case Expr.Call call -> {
                Func function = Arrays.stream(Func.values()).filter(f -> f.sql.equals(call.function())).findFirst()
                        .orElse(null);
                List<IndexExpression> arguments = new ArrayList<>();
                for (Expr argument : call.arguments()) {
                    arguments.add(convert(argument, column, depth + 1));
                }
                yield function == null || arguments.stream().anyMatch(Objects::isNull) ? null
                        : new Call(function, arguments);
            }
            case Expr.Extract extract -> {
                Field field = Arrays.stream(Field.values()).filter(f -> f.name().equalsIgnoreCase(extract.field()))
                        .findFirst().orElse(null);
                IndexExpression source = convert(extract.source(), column, depth + 1);
                yield field == null || source == null ? null : new Extract(field, source);
            }
            case Expr.Binary binary -> {
                Operator operator = Arrays.stream(Operator.values())
                        .filter(o -> o.sql.equals(binary.operator())).findFirst().orElse(null);
                IndexExpression left = convert(binary.left(), column, depth + 1);
                IndexExpression right = convert(binary.right(), column, depth + 1);
                yield operator == null || left == null || right == null ? null : new Binary(operator, left, right);
            }
            default -> null;
        };
    }

    private static IndexExpression literal(String token) {
        if (token.equals("true") || token.equals("false")) {
            return new Bool(token.equals("true"));
        }
        if (token.length() >= 2 && token.startsWith("'") && token.endsWith("'")) {
            String body = token.substring(1, token.length() - 1);
            String decoded = body.replace("''", "'");
            // A quote left alone would mean the token is not one literal.
            if (body.replace("''", "").indexOf('\'') >= 0 || decoded.length() > Text.MAX_LENGTH
                    || decoded.indexOf('\0') >= 0) {
                return null;
            }
            return new Text(decoded);
        }
        return Numeric.NUMBER.matcher(token).matches() ? new Numeric(token) : null;
    }
}
