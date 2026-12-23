package dev.karadurmus.queryxray.plan;

/** What the planner expected. {@code rows} is per execution, and per process below a parallel scan. */
public record Estimate(double startupCost, double totalCost, double rows, int width) {
}
