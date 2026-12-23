package dev.karadurmus.queryxray.plan;

/** Block counts of one node. PostgreSQL reports them as totals over all loops and workers, children included. */
public record Buffers(long sharedHit, long sharedRead, long tempRead, long tempWritten) {

    public static final Buffers NONE = new Buffers(0, 0, 0, 0);
}
