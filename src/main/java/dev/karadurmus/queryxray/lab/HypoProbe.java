package dev.karadurmus.queryxray.lab;

import java.util.ArrayList;
import java.util.List;

import dev.karadurmus.queryxray.advisor.CostProbe;
import dev.karadurmus.queryxray.advisor.IndexCandidate;
import dev.karadurmus.queryxray.plan.Operation;
import dev.karadurmus.queryxray.plan.Plan;
import dev.karadurmus.queryxray.plan.PlanParser;

/** Planner estimates with hypothetical indexes (HypoPG). Nothing is built; the plan is not executed. */
final class HypoProbe implements CostProbe {

    private final Session session;
    private final String sql;

    HypoProbe(Session session, String sql) {
        this.session = session;
        this.sql = sql;
    }

    @Override
    public Estimate estimate(List<IndexCandidate> indexes) {
        session.rows("SELECT hypopg_reset()");
        session.execute("SAVEPOINT probe");
        try {
            List<String> names = new ArrayList<>();
            long size = 0;
            for (IndexCandidate index : indexes) {
                List<String> created = session
                        .rows("SELECT indexrelid, indexname FROM hypopg_create_index(?)", index.ddl()).getFirst();
                names.add(created.get(1));
                size += Long.parseLong(session
                        .rows("SELECT hypopg_relation_size(?::oid)", created.get(0)).getFirst().getFirst());
            }
            Plan plan = PlanParser.parse(session.explain(sql, "VERBOSE"));
            List<Boolean> used = names.stream().map(name -> plan.root().stream()
                    .anyMatch(n -> n.operation() instanceof Operation.Scan s && name.equals(s.index()))).toList();
            session.execute("RELEASE SAVEPOINT probe");
            return new Estimate(plan.root().estimate().totalCost(), used, size);
        } catch (QueryRejectedException e) {
            session.execute("ROLLBACK TO SAVEPOINT probe");
            throw new IllegalArgumentException(e.getMessage(), e);
        }
    }
}
