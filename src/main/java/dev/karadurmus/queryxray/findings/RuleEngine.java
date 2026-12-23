package dev.karadurmus.queryxray.findings;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Runs every rule over every node and puts the most expensive problems first. */
public final class RuleEngine {

    private static final List<Rule> RULES = List.of(new ScanRules(), new FlowRules(), new SpillRules());

    private RuleEngine() {
    }

    public static List<Finding> examine(PlanView view) {
        List<Finding> findings = new ArrayList<>();
        view.plan().root().stream().forEach(node -> RULES.forEach(rule -> rule.check(node, view, findings::add)));
        findings.sort(Comparator.comparingDouble(Finding::share).reversed());
        return List.copyOf(findings);
    }
}
