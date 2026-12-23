package dev.karadurmus.queryxray.findings;

import static dev.karadurmus.queryxray.findings.Rule.finding;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import dev.karadurmus.queryxray.plan.NodeMetrics;
import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.PlanNode;
import dev.karadurmus.queryxray.plan.Relationship;

/** Problems of how rows flow between nodes: wrong estimates, repetition and work that is thrown away. */
final class FlowRules implements Rule {

    @Override
    public void check(PlanNode node, PlanView view, Consumer<Finding> report) {
        NodeMetrics metrics = view.metrics(node);
        if (metrics.neverExecuted()) {
            return;
        }
        misestimate(node, view, report);
        readForAJoin(node, view, report);
        if (node.relationship() == Relationship.SUBPLAN && metrics.loops() >= 10) {
            report.accept(finding(Finding.Code.REPEATED_SUBPLAN, node, view.share(metrics.totalMs()),
                    Map.of("loops", Math.round(metrics.loops()), "totalMs", metrics.totalMs())));
        }
        if (node.operation() instanceof Operation.Join join && join.kind() == Operation.JoinKind.NESTED_LOOP) {
            node.children().stream().filter(c -> c.relationship() == Relationship.INNER).findFirst()
                    .filter(inner -> view.metrics(inner).loops() >= 10_000
                            && view.share(view.metrics(inner).totalMs()) >= 0.2)
                    .ifPresent(inner -> report.accept(finding(Finding.Code.NESTED_LOOP_MANY, node,
                            view.share(view.metrics(inner).totalMs()),
                            Map.of("loops", Math.round(view.metrics(inner).loops())))));
        }
        if (node.operation() instanceof Operation.Scan scan && scan.kind() == Operation.ScanKind.CTE
                && metrics.rowsRemoved() >= 1000 && metrics.rowsRemoved() >= 9 * metrics.rows()) {
            report.accept(finding(Finding.Code.CTE_FENCE, node, view.share(cteCost(node, scan, view)), Map.of(
                    "cte", scan.cteName(), "removed", Math.round(metrics.rowsRemoved()),
                    "kept", Math.round(metrics.rows()), "filter", node.conditions().filter())));
        }
        if (node.operation() instanceof Operation.Limit) {
            node.children().stream().filter(c -> c.relationship() == Relationship.OUTER).findFirst()
                    .ifPresent(child -> {
                        double skipped = view.metrics(child).rows() - metrics.rows();
                        if (skipped >= 1000) {
                            report.accept(finding(Finding.Code.OFFSET_PAGING, node, view.share(metrics.totalMs()),
                                    Map.of("skipped", Math.round(skipped), "returned", Math.round(metrics.rows()))));
                        }
                    });
        }
    }

    /** A hash or merge join that reads a whole table only to match a small part of it. */
    private void readForAJoin(PlanNode node, PlanView view, Consumer<Finding> report) {
        if (!(node.operation() instanceof Operation.Join join) || join.kind() == Operation.JoinKind.NESTED_LOOP) {
            return;
        }
        double matched = view.metrics(node).rows();
        for (PlanNode side : node.children()) {
            // The build side of a hash join sits below a Hash (or Sort) node.
            PlanNode input = side.operation() instanceof Operation.Hash || side.operation() instanceof Operation.Sort
                    ? side.children().getFirst()
                    : side;
            if (input.operation() instanceof Operation.Scan scan && scan.kind() == Operation.ScanKind.SEQ
                    && input.conditions().filter() == null) {
                double read = view.metrics(input).rows();
                if (read >= 100_000 && matched * 10 <= read) {
                    double spent = view.metrics(input).selfMs() + view.metrics(node).selfMs();
                    String condition = node.conditions().hashCond() != null ? node.conditions().hashCond()
                            : String.valueOf(node.conditions().mergeCond());
                    report.accept(finding(Finding.Code.JOIN_READS_ALL, input, view.share(spent), Map.of(
                            "table", scan.relation(), "read", Math.round(read), "matched", Math.round(matched),
                            "condition", condition)));
                }
            }
        }
    }

    private static double cteCost(PlanNode reader, Operation.Scan scan, PlanView view) {
        double producing = view.plan().root().stream()
                .filter(n -> ("CTE " + scan.cteName()).equals(n.subplanName()))
                .mapToDouble(n -> view.metrics(n).totalMs()).sum();
        return Math.max(producing, view.metrics(reader).totalMs());
    }

    /** Reports where a wrong estimate starts, not every node that inherits it. */
    private void misestimate(PlanNode node, PlanView view, Consumer<Finding> report) {
        if (!isWrong(node, view) || node.children().stream().anyMatch(c -> isWrong(c, view))) {
            return;
        }
        NodeMetrics metrics = view.metrics(node);
        Optional<PlanNode> victim = nestedLoopAbove(node, view);
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("estimated", Math.round(metrics.comparableEstimate()));
        facts.put("actual", Math.round(metrics.comparableActual()));
        facts.put("factor", metrics.errorFactor());
        facts.put("under", metrics.underestimated());
        victim.ifPresent(v -> facts.put("nestedLoop", v.id()));
        if (node.conditions().filter() != null) {
            facts.put("filter", node.conditions().filter());
        }
        double share = view.share(victim.map(v -> view.metrics(v).totalMs()).orElse(metrics.selfMs()));
        report.accept(finding(Finding.Code.MISESTIMATE, node, share, facts));
    }

    private static boolean isWrong(PlanNode node, PlanView view) {
        NodeMetrics m = view.metrics(node);
        return !m.neverExecuted() && !(m.stoppedEarly() && !m.underestimated()) && m.errorFactor() >= 10
                && Math.abs(m.comparableActual() - m.comparableEstimate()) >= 500;
    }

    /** A nested loop chosen because its outer side was expected to be small. */
    private static Optional<PlanNode> nestedLoopAbove(PlanNode node, PlanView view) {
        PlanNode current = node;
        Optional<PlanNode> parent = view.parent(current);
        while (parent.isPresent()) {
            if (parent.get().operation() instanceof Operation.Join join
                    && join.kind() == Operation.JoinKind.NESTED_LOOP && current.relationship() == Relationship.OUTER) {
                return parent;
            }
            current = parent.get();
            parent = view.parent(current);
        }
        return Optional.empty();
    }
}
