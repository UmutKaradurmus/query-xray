package dev.karadurmus.queryxray.findings;

import static dev.karadurmus.queryxray.findings.Rule.finding;

import java.util.Map;
import java.util.function.Consumer;

import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.PlanNode;

/** Sorts and hash tables that did not fit into work_mem. */
final class SpillRules implements Rule {

    @Override
    public void check(PlanNode node, PlanView view, Consumer<Finding> report) {
        double share = view.share(view.metrics(node).selfMs());
        switch (node.operation()) {
            case Operation.Sort sort when sort.onDisk() -> report.accept(finding(Finding.Code.SORT_SPILL, node,
                    share, Map.of("diskKb", sort.spaceKb(), "keys", String.join(", ", sort.keys()))));
            case Operation.Hash hash when hash.batches() > 1 -> report.accept(finding(Finding.Code.HASH_SPILL, node,
                    share, Map.of("batches", hash.batches(), "peakKb", hash.peakKb())));
            case Operation.Aggregate aggregate when aggregate.diskKb() > 0 -> report.accept(finding(
                    Finding.Code.HASH_SPILL, node, share,
                    Map.of("batches", aggregate.batches(), "diskKb", aggregate.diskKb())));
            default -> {
            }
        }
    }
}
