package dev.karadurmus.queryxray.advisor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class IndexSearchTest {

    private static IndexCandidate on(String table, String column) {
        return new IndexCandidate("bookshop", table, "btree",
                List.of(new IndexCandidate.Key(column, null, false, null)), List.of(), null,
                Set.of(IndexCandidate.Reason.EQUALITY));
    }

    /** A planner that answers from a table of costs, keyed by the indexed columns. */
    private static CostProbe planner(double base, Map<String, Double> costs) {
        return indexes -> {
            if (indexes.stream().anyMatch(i -> i.keys().getFirst().column().equals("broken"))) {
                throw new IllegalArgumentException("functions in index expression must be marked IMMUTABLE");
            }
            String key = indexes.stream().map(i -> i.keys().getFirst().column()).sorted()
                    .collect(Collectors.joining("+"));
            double cost = indexes.isEmpty() ? base : costs.getOrDefault(key, base);
            return new CostProbe.Estimate(cost, indexes.stream().map(i -> cost < base).toList(), 8192);
        };
    }

    private final IndexSearch search = new IndexSearch();

    @Test
    void ordersOptionsByPlannerCostAndDropsThoseThatBarelyHelp() {
        var result = search.search(List.of(on("t", "a"), on("t", "b"), on("t", "c")),
                planner(1000, Map.of("a", 400.0, "b", 100.0, "c", 950.0)));

        assertThat(result.options()).extracting(o -> o.indexes().getFirst().keys().getFirst().column())
                .containsExactly("b", "a");
        assertThat(result.tried()).hasSize(3);
    }

    @Test
    void addsASecondIndexOnAnotherTableWhenOnlyTogetherTheyPayOff() {
        var result = search.search(List.of(on("lines", "order_id"), on("orders", "customer_id")),
                planner(1000, Map.of("order_id", 500.0, "customer_id_", 990.0, "customer_id+order_id", 20.0)));

        assertThat(result.options().getFirst().indexes()).hasSize(2);
        assertThat(result.options().getFirst().cost()).isEqualTo(20);
    }

    /** The planner may prefer a much larger index by a hair; the lean one is built too, so they are compared. */
    @Test
    void alsoBuildsTheLeanerPairThatPaysOff() {
        var candidates = List.of(on("lines", "order_id"), on("orders", "customer_id"), on("orders", "wide"));
        CostProbe probe = indexes -> {
            boolean lines = indexes.stream().anyMatch(i -> i.table().equals("lines"));
            boolean wide = indexes.stream().anyMatch(i -> i.keys().getFirst().column().equals("wide"));
            double cost = indexes.isEmpty() ? 1000 : !lines ? 900 : indexes.size() == 1 ? 500 : wide ? 20 : 40;
            long size = indexes.stream().mapToLong(i -> i.keys().getFirst().column().equals("wide") ? 60 : 30).sum();
            return new CostProbe.Estimate(cost, indexes.stream().map(i -> true).toList(), size);
        };

        var result = search.search(candidates, probe);

        assertThat(result.options()).extracting(o -> o.indexes().stream()
                        .map(i -> i.keys().getFirst().column()).collect(Collectors.joining("+")))
                .containsExactly("order_id+wide", "order_id+customer_id", "order_id");
    }

    @Test
    void reportsRejectedDefinitionsAndOffersNothingWhenNothingHelps() {
        var result = search.search(List.of(on("t", "broken"), on("t", "a")), planner(1000, Map.of()));

        assertThat(result.options()).isEmpty();
        assertThat(result.tried().getFirst().error()).contains("IMMUTABLE");
        assertThat(result.tried().getFirst().cost()).isNull();
    }
}
