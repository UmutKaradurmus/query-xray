package dev.karadurmus.queryxray.findings;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.plan.NodeMetrics;
import dev.karadurmus.queryxray.plan.Plan;
import dev.karadurmus.queryxray.plan.PlanArithmetic;
import dev.karadurmus.queryxray.plan.PlanNode;

/** A plan with its derived figures, as the rules see it. */
public final class PlanView {

    private final Plan plan;
    private final Catalog catalog;
    private final Map<Integer, NodeMetrics> metrics;
    private final Map<Integer, PlanNode> parents = new HashMap<>();

    public PlanView(Plan plan, Catalog catalog) {
        this.plan = plan;
        this.catalog = catalog;
        this.metrics = PlanArithmetic.of(plan.root());
        plan.root().stream().forEach(n -> n.children().forEach(c -> parents.put(c.id(), n)));
    }

    public Plan plan() {
        return plan;
    }

    public Catalog catalog() {
        return catalog;
    }

    public NodeMetrics metrics(PlanNode node) {
        return metrics.get(node.id());
    }

    public Optional<PlanNode> parent(PlanNode node) {
        return Optional.ofNullable(parents.get(node.id()));
    }

    /** The share of the query's run time that is this much. */
    public double share(double milliseconds) {
        double total = metrics.get(plan.root().id()).totalMs();
        return total <= 0 ? 0 : Math.min(1, milliseconds / total);
    }
}
