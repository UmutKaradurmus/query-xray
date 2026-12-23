package dev.karadurmus.queryxray.findings;

import java.util.function.Consumer;

import dev.karadurmus.queryxray.plan.PlanNode;

/** Looks at one node and reports what is wrong with it. */
interface Rule {

    void check(PlanNode node, PlanView view, Consumer<Finding> report);

    static Finding finding(Finding.Code code, PlanNode node, double share, java.util.Map<String, Object> facts) {
        return new Finding(code, node.id(), Finding.Severity.of(share), share, facts);
    }
}
