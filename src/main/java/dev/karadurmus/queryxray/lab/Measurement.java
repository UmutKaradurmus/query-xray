package dev.karadurmus.queryxray.lab;

import java.util.ArrayList;
import java.util.List;

import dev.karadurmus.queryxray.plan.Plan;
import dev.karadurmus.queryxray.plan.PlanParser;

/**
 * The benchmark method, the same for both sides of a comparison: one run to warm the caches (discarded), one
 * instrumented run for the picture, then several runs with per-node timing off, which adds far less overhead.
 *
 * @param plan the instrumented run
 */
public record Measurement(Plan plan, Timing timing) {

    /** A query this slow is repeated fewer times. */
    private static final double SLOW_MS = 2000;
    private static final int RUNS_WHEN_SLOW = 3;

    static Measurement take(Session session, String sql, int runs) {
        double warmUp = PlanParser.parse(session.explain(sql, "ANALYZE")).executionMs();
        Plan plan = PlanParser.parse(session.explain(sql, "ANALYZE, BUFFERS, VERBOSE, SETTINGS"));
        List<Double> times = new ArrayList<>();
        double planning = 0;
        int repeat = warmUp > SLOW_MS ? RUNS_WHEN_SLOW : runs;
        for (int i = 0; i < repeat; i++) {
            Plan timed = PlanParser.parse(session.explain(sql, "ANALYZE, TIMING OFF"));
            times.add(timed.executionMs());
            planning += timed.planningMs();
        }
        return new Measurement(plan, Timing.of(times, planning / repeat));
    }
}
