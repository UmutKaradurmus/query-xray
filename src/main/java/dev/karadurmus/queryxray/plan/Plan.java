package dev.karadurmus.queryxray.plan;

import java.util.Map;

/** A whole EXPLAIN result. {@code settings} are the planner settings that differ from the built-in defaults. */
public record Plan(PlanNode root, double planningMs, double executionMs, Map<String, String> settings) {
}
