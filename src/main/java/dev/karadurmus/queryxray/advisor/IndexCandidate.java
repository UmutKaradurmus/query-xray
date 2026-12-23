package dev.karadurmus.queryxray.advisor;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import dev.karadurmus.queryxray.condition.Identifiers;

/**
 * An index worth trying.
 *
 * @param keys    key parts as they appear between the parentheses of CREATE INDEX
 * @param where   condition of a partial index, or {@code null}
 * @param reasons why each part is there, for the explanation
 */
public record IndexCandidate(String schema, String table, String method, List<Key> keys, List<String> include,
        Condition where, Set<Reason> reasons) {

    public enum Reason {
        EQUALITY, JOIN, RANGE, ORDER, PARTIAL, COVERING, EXPRESSION, PREFIX, BLOCK_RANGE
    }

    /** @param column column name or, for an expression key, its SQL */
    public record Key(String column, IndexExpression expression, boolean descending, String operatorClass) {

        private static final Set<String> OPERATOR_CLASSES = Set.of("text_pattern_ops", "varchar_pattern_ops");

        public Key {
            if (operatorClass != null && !OPERATOR_CLASSES.contains(operatorClass)) {
                throw new IllegalArgumentException("Unknown operator class");
            }
        }

        static Key of(IndexExpression expression) {
            return new Key(expression.sql(), expression, false, null);
        }

        boolean isExpression() {
            return expression != null;
        }

        String sql() {
            String text = expression != null ? "(" + expression.sql() + ")" : Identifiers.quote(column);
            if (operatorClass != null) {
                text += " " + operatorClass;
            }
            return descending ? text + " DESC" : text;
        }
    }

    /** {@code column = constant}, the only condition a partial index is given. */
    public record Condition(String column, IndexExpression constant) {

        String sql() {
            return Identifiers.quote(column) + " = " + constant.sql();
        }
    }

    public IndexCandidate {
        if (!method.equals("btree") && !method.equals("brin")) {
            throw new IllegalArgumentException("Unknown index method");
        }
    }

    /**
     * The statement that creates this index, the same text that is shown, tried hypothetically and built. Every
     * name in it is quoted and every other part comes from {@link IndexExpression} or a fixed list.
     */
    public String ddl() {
        return ddl("");
    }

    /** {@link #ddl()} with an index name of the application's choosing. */
    public String ddl(String name) {
        if (!name.matches("[a-z0-9_]*")) {
            throw new IllegalArgumentException("Bad index name");
        }
        StringBuilder ddl = new StringBuilder("CREATE INDEX ");
        if (!name.isEmpty()) {
            ddl.append(name).append(' ');
        }
        ddl.append("ON ").append(Identifiers.quote(schema)).append('.').append(Identifiers.quote(table));
        if (!method.equals("btree")) {
            ddl.append(" USING ").append(method);
        }
        ddl.append(keys.stream().map(Key::sql).collect(Collectors.joining(", ", " (", ")")));
        if (!include.isEmpty()) {
            ddl.append(include.stream().map(Identifiers::quote).collect(Collectors.joining(", ", " INCLUDE (", ")")));
        }
        if (where != null) {
            ddl.append(" WHERE ").append(where.sql());
        }
        return ddl.toString();
    }

    public boolean hasExpression() {
        return keys.stream().anyMatch(Key::isExpression);
    }
}
