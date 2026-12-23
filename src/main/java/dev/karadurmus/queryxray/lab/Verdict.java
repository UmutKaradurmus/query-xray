package dev.karadurmus.queryxray.lab;

/** What the measurements say about an index. Overlapping spreads count as no difference. */
public enum Verdict {
    /** At least a third faster and every run beat every run without the index. */
    FASTER,
    /** Every run was faster, but not by much. */
    SLIGHTLY_FASTER,
    NO_DIFFERENCE,
    SLOWER;

    static Verdict of(Timing before, Timing after) {
        if (after.maxMs() < before.minMs()) {
            return after.medianMs() <= before.medianMs() * 2 / 3 ? FASTER : SLIGHTLY_FASTER;
        }
        return after.minMs() > before.maxMs() ? SLOWER : NO_DIFFERENCE;
    }
}
