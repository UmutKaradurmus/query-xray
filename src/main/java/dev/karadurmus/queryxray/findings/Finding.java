package dev.karadurmus.queryxray.findings;

import java.util.Map;

/**
 * A named problem. The wording lives in the user interface; the server supplies the evidence.
 *
 * @param share the part of the query's run time spent where the problem is, 0 to 1
 * @param facts the numbers and expressions the explanation quotes
 */
public record Finding(Code code, int nodeId, Severity severity, double share, Map<String, Object> facts) {

    public enum Code {
        SELECTIVE_SEQ_SCAN, FILTER_AFTER_INDEX, LOSSY_BITMAP, FUNCTION_ON_COLUMN, CAST_ON_COLUMN, LEADING_WILDCARD,
        MISESTIMATE, NESTED_LOOP_MANY, JOIN_READS_ALL, REPEATED_SUBPLAN, CTE_FENCE, OFFSET_PAGING, SORT_SPILL, HASH_SPILL
    }

    public enum Severity {
        HIGH, MEDIUM, LOW;

        static Severity of(double share) {
            return share >= 0.5 ? HIGH : share >= 0.2 ? MEDIUM : LOW;
        }
    }
}
