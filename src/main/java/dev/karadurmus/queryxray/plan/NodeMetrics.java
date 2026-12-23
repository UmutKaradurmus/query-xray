package dev.karadurmus.queryxray.plan;

/**
 * What a node costs by itself, derived from the cumulative numbers PostgreSQL reports.
 *
 * @param totalMs           wall-clock time of the node including its subtree, over all loops
 * @param selfMs            the part of it that no child accounts for
 * @param processes         processes that shared the work (1 outside a parallel section)
 * @param rows              rows the node produced over all loops and processes
 * @param comparableEstimate the planner's row estimate, on the same footing as {@code comparableActual}
 * @param comparableActual  the actual rows to set against the estimate
 * @param errorFactor       how many times the estimate is off, at least 1
 * @param underestimated    true if more rows came than expected
 * @param stoppedEarly      the parent may stop reading before the node is finished, so fewer rows prove nothing
 * @param rowsRemoved       rows read and discarded by filters and rechecks, over all loops
 */
public record NodeMetrics(double totalMs, double selfMs, int processes, double loops, double rows,
        double comparableEstimate, double comparableActual, double errorFactor, boolean underestimated,
        boolean stoppedEarly, boolean neverExecuted, Buffers selfBuffers, double rowsRemoved) {
}
