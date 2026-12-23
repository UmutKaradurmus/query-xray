package dev.karadurmus.queryxray.plan;

/** Rows read and then thrown away, averaged per loop like the row counts. */
public record RowsRemoved(double byFilter, double byJoinFilter, double byRecheck) {

    public static final RowsRemoved NONE = new RowsRemoved(0, 0, 0);
}
