package dev.karadurmus.queryxray.advisor;

/**
 * One condition on one column of a scanned table that an index could serve.
 *
 * @param column     the column name, or the SQL of the indexed expression
 * @param expression the indexed expression, for {@link Kind#EXPRESSION} only
 * @param constant   the constant compared with, when there is one; used for partial indexes
 */
record Predicate(Kind kind, String column, IndexExpression expression, IndexExpression constant) {

    enum Kind {
        /** {@code col = constant} or {@code col IN (...)}. */
        EQUALITY,
        /** {@code col = other.col}: an equality whose value changes per outer row. */
        JOIN,
        /** {@code <, <=, >, >=} */
        RANGE,
        /** {@code LIKE 'abc%'} */
        PREFIX,
        /** An equality or range on a function of a column. */
        EXPRESSION
    }
}
