package dev.karadurmus.queryxray.advisor;

import java.util.List;

/** Asks the planner what the query would cost if these indexes existed. */
public interface CostProbe {

    /**
     * @param cost      the planner's total cost of the query
     * @param used      which of the given indexes its plan would use, by position
     * @param sizeBytes estimated size of all the given indexes together
     */
    record Estimate(double cost, List<Boolean> used, long sizeBytes) {
    }

    /** @throws IllegalArgumentException if PostgreSQL rejects an index definition */
    Estimate estimate(List<IndexCandidate> indexes);
}
