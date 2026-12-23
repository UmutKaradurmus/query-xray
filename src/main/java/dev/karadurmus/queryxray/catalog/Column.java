package dev.karadurmus.queryxray.catalog;

/**
 * A column and what the statistics say about it.
 *
 * @param distinct    number of distinct values (already resolved from pg_stats' relative form)
 * @param correlation how closely the value order follows the physical row order, -1 to 1
 */
public record Column(String name, String type, double distinct, double correlation) {
}
