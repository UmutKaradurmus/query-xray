package dev.karadurmus.queryxray.condition;

import java.util.List;
import java.util.stream.Collectors;

/** An expression as PostgreSQL deparses it in EXPLAIN VERBOSE, as far as the advisor needs to understand it. */
public sealed interface Expr {

    /**
     * The expression as text, without the table qualifier, for display and comparison. It repeats what the plan
     * said and is never part of a statement; index definitions are written by the advisor's IndexExpression.
     */
    String sql();

    record Column(String alias, String name) implements Expr {

        @Override
        public String sql() {
            return Identifiers.quote(name);
        }
    }

    record Literal(String text) implements Expr {

        @Override
        public String sql() {
            return text;
        }
    }

    record Cast(Expr operand, String type) implements Expr {

        @Override
        public String sql() {
            return operand instanceof Column || operand instanceof Literal
                    ? operand.sql() + "::" + type
                    : "(" + operand.sql() + ")::" + type;
        }
    }

    record Call(String function, List<Expr> arguments) implements Expr {

        @Override
        public String sql() {
            return function + arguments.stream().map(Expr::sql).collect(Collectors.joining(", ", "(", ")"));
        }
    }

    /** {@code EXTRACT(field FROM source)}, which has its own syntax. */
    record Extract(String field, Expr source) implements Expr {

        @Override
        public String sql() {
            return "EXTRACT(" + field + " FROM " + source.sql() + ")";
        }
    }

    /** A binary operator, comparisons and arithmetic alike. */
    record Binary(String operator, Expr left, Expr right) implements Expr {

        @Override
        public String sql() {
            return "(" + left.sql() + " " + operator + " " + right.sql() + ")";
        }
    }

    /** {@code x = ANY (array)}, which is how IN lists are printed. */
    record AnyOf(Expr left, String operator, Expr array) implements Expr {

        @Override
        public String sql() {
            return left.sql() + " " + operator + " ANY (" + array.sql() + ")";
        }
    }

    record IsNull(Expr operand, boolean negated) implements Expr {

        @Override
        public String sql() {
            return operand.sql() + (negated ? " IS NOT NULL" : " IS NULL");
        }
    }

    record And(List<Expr> terms) implements Expr {

        @Override
        public String sql() {
            return terms.stream().map(Expr::sql).collect(Collectors.joining(" AND ", "(", ")"));
        }
    }

    record Or(List<Expr> terms) implements Expr {

        @Override
        public String sql() {
            return terms.stream().map(Expr::sql).collect(Collectors.joining(" OR ", "(", ")"));
        }
    }

    record Not(Expr operand) implements Expr {

        @Override
        public String sql() {
            return "NOT " + operand.sql();
        }
    }

    /** Something the parser does not model, such as a reference to a sub-plan. */
    record Opaque(String text) implements Expr {

        @Override
        public String sql() {
            return text;
        }
    }
}
