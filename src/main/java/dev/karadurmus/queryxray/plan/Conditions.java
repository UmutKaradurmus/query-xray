package dev.karadurmus.queryxray.plan;

/** The deparsed expressions of a node, as EXPLAIN VERBOSE prints them; absent ones are {@code null}. */
public record Conditions(String filter, String indexCond, String recheckCond, String hashCond, String mergeCond,
        String joinFilter) {

    public static final Conditions NONE = new Conditions(null, null, null, null, null, null);
}
