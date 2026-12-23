package dev.karadurmus.queryxray.lab;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.karadurmus.queryxray.findings.PlanView;
import dev.karadurmus.queryxray.plan.Buffers;
import dev.karadurmus.queryxray.plan.NodeMetrics;
import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.PlanNode;

/**
 * A measured plan as the user interface draws it.
 *
 * @param planMs time spent inside the plan of the instrumented run
 */
public record PlanReport(Node root, Timing timing, double planMs, double executionMs, Map<String, String> settings) {

    /** One node with its derived figures; see {@link NodeMetrics} for their meaning. */
    public record Node(int id, String type, String relation, String alias, String index, String subplan,
            Map<String, String> details, double estimate, double actual, double errorFactor, boolean underestimated,
            boolean stoppedEarly, boolean neverExecuted, double rows, double loops, int processes, double selfMs,
            double totalMs, double rowsRemoved, Buffers buffers, List<Node> children) {
    }

    static PlanReport of(Measurement measurement, PlanView view) {
        var plan = measurement.plan();
        return new PlanReport(node(plan.root(), view), measurement.timing(), view.metrics(plan.root()).totalMs(),
                plan.executionMs(), plan.settings());
    }

    private static Node node(PlanNode node, PlanView view) {
        NodeMetrics m = view.metrics(node);
        Operation.Scan scan = node.operation() instanceof Operation.Scan s ? s : null;
        return new Node(node.id(), node.type(), scan == null ? null : scan.relation(),
                scan == null ? null : scan.alias(), scan == null ? null : scan.index(), node.subplanName(),
                details(node), m.comparableEstimate(), m.comparableActual(), m.errorFactor(), m.underestimated(),
                m.stoppedEarly(), m.neverExecuted(), m.rows(), m.loops(), m.processes(), m.selfMs(), m.totalMs(),
                m.rowsRemoved(), m.selfBuffers(), node.children().stream().map(c -> node(c, view)).toList());
    }

    private static Map<String, String> details(PlanNode node) {
        Map<String, String> details = new LinkedHashMap<>();
        var c = node.conditions();
        put(details, "indexCond", c.indexCond());
        put(details, "recheckCond", c.recheckCond());
        put(details, "hashCond", c.hashCond());
        put(details, "mergeCond", c.mergeCond());
        put(details, "joinFilter", c.joinFilter());
        put(details, "filter", c.filter());
        switch (node.operation()) {
            case Operation.Join join -> put(details, "joinType", join.joinType());
            case Operation.Sort sort -> {
                put(details, "sortKey", String.join(", ", sort.keys()));
                put(details, "sortMethod", sort.method());
                put(details, sort.onDisk() ? "disk" : "memory", sort.spaceKb() + " kB");
            }
            case Operation.Hash hash -> put(details, "batches", String.valueOf(hash.batches()));
            case Operation.Aggregate aggregate -> {
                put(details, "strategy", aggregate.strategy());
                put(details, "groupKey", aggregate.groupKeys().isEmpty() ? null
                        : String.join(", ", aggregate.groupKeys()));
                put(details, "disk", aggregate.diskKb() > 0 ? aggregate.diskKb() + " kB" : null);
            }
            case Operation.Gather gather ->
                put(details, "workers", gather.workersLaunched() + " / " + gather.workersPlanned());
            default -> {
            }
        }
        return details;
    }

    private static void put(Map<String, String> details, String key, String value) {
        if (value != null) {
            details.put(key, value);
        }
    }
}
