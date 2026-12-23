package dev.karadurmus.queryxray.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Tries every candidate on the planner, then tries adding a second index to the best one. Planner costs only
 * choose what is worth building; whether it helps is decided by running the query.
 */
public final class IndexSearch {

    /** An index must lower the planner's cost at least this much to be built. */
    private static final double WORTHWHILE = 0.9;
    /** A second index must lower the cost of the best single one at least this much. */
    private static final double SECOND_WORTHWHILE = 0.8;
    private static final double SAME_COST = 1.05;
    private static final double LEANER = 0.9;
    private static final int MAX_OPTIONS = 3;

    private record Pair(Option option, long sizeBytes) {
    }

    /**
     * @param cost  planner cost with this index alone, {@code null} if PostgreSQL rejected the definition
     * @param error why it was rejected
     */
    public record Tried(IndexCandidate index, Double cost, boolean used, long sizeBytes, String error) {
    }

    /** A set of one or two indexes to build and measure. */
    public record Option(List<IndexCandidate> indexes, double cost) {
    }

    public record Result(double baseCost, List<Tried> tried, List<Option> options) {
    }

    public Result search(List<IndexCandidate> candidates, CostProbe probe) {
        double base = probe.estimate(List.of()).cost();
        List<Tried> tried = new ArrayList<>();
        for (IndexCandidate candidate : candidates) {
            try {
                CostProbe.Estimate estimate = probe.estimate(List.of(candidate));
                tried.add(new Tried(candidate, estimate.cost(), estimate.used().getFirst(), estimate.sizeBytes(),
                        null));
            } catch (IllegalArgumentException rejected) {
                tried.add(new Tried(candidate, null, false, 0, rejected.getMessage()));
            }
        }

        List<Option> options = new ArrayList<>(tried.stream()
                .filter(t -> t.used() && t.cost() < base * WORTHWHILE)
                .sorted(Comparator.comparingDouble(Tried::cost).thenComparingLong(Tried::sizeBytes))
                .map(t -> new Option(List.of(t.index()), t.cost()))
                .toList());
        pair(base, tried, options, probe);
        options.sort(Comparator.comparingDouble(Option::cost));
        return new Result(base, List.copyOf(tried), List.copyOf(options.subList(0,
                Math.min(MAX_OPTIONS, options.size()))));
    }

    /** A join can need an index on each side before either of them pays off. */
    private void pair(double base, List<Tried> tried, List<Option> options, CostProbe probe) {
        List<Tried> ranked = tried.stream().filter(t -> t.cost() != null)
                .sorted(Comparator.comparingDouble(Tried::cost)).toList();
        if (ranked.isEmpty()) {
            return;
        }
        IndexCandidate first = ranked.getFirst().index();
        double bestCost = Math.min(base, ranked.getFirst().cost());
        List<Pair> pairs = new ArrayList<>();
        for (Tried other : ranked.subList(1, ranked.size())) {
            if (other.index().table().equals(first.table())) {
                continue;
            }
            CostProbe.Estimate estimate = probe.estimate(List.of(first, other.index()));
            boolean bothUsed = estimate.used().stream().allMatch(Boolean::booleanValue);
            if (bothUsed && estimate.cost() < bestCost * SECOND_WORTHWHILE) {
                pairs.add(new Pair(new Option(List.of(first, other.index()), estimate.cost()), estimate.sizeBytes()));
            }
        }
        // Among pairs the planner can hardly tell apart, the smaller one is cheaper to keep.
        pairs.stream().mapToDouble(p -> p.option().cost()).min().ifPresent(cheapest -> pairs.stream()
                .filter(p -> p.option().cost() <= cheapest * SAME_COST)
                .min(Comparator.comparingLong(Pair::sizeBytes))
                .ifPresent(chosen -> {
                    options.add(chosen.option());
                    // A leaner pair that also pays off is built as well: whether the chosen one (a covering index,
                    // say) earns its extra size is something to measure, not to take from the planner's estimate.
                    pairs.stream().min(Comparator.comparingLong(Pair::sizeBytes))
                            .filter(leanest -> leanest.sizeBytes() < chosen.sizeBytes() * LEANER)
                            .ifPresent(leanest -> options.add(leanest.option()));
                }));
    }
}
