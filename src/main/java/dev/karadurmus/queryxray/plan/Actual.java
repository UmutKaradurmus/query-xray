package dev.karadurmus.queryxray.plan;

/** What happened. Times and rows are averages per loop; {@code loops == 0} means the node never ran. */
public record Actual(double startupMs, double totalMs, double rows, double loops) {

    public static final Actual NONE = new Actual(0, 0, 0, 0);
}
