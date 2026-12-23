package dev.karadurmus.queryxray.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import dev.karadurmus.queryxray.DatabaseTest;
import dev.karadurmus.queryxray.plan.NodeMetrics;
import dev.karadurmus.queryxray.plan.Plan;
import dev.karadurmus.queryxray.plan.PlanArithmetic;
import dev.karadurmus.queryxray.plan.PlanParser;
import tools.jackson.databind.JsonNode;

/** The arithmetic against plans the server produces now, not only against stored ones. */
class CuratedQueriesTest extends DatabaseTest {

    @Autowired
    private Database database;

    @Test
    void theSelfTimesOfEveryCuratedPlanAddUpToItsRoot() {
        List<String> queries = get("/api/queries").json().valueStream().map((JsonNode q) -> q.path("sql").asString())
                .toList();

        for (String sql : queries) {
            Plan plan;
            try (Session session = database.reader()) {
                plan = PlanParser.parse(session.explain(sql, "ANALYZE, BUFFERS, VERBOSE, SETTINGS"));
            }
            var metrics = PlanArithmetic.of(plan.root());
            double total = metrics.get(plan.root().id()).totalMs();

            assertThat(metrics.values().stream().mapToDouble(NodeMetrics::selfMs).sum()).as(sql)
                    .isCloseTo(total, within(Math.max(0.5, total * 0.03)));
            assertThat(metrics.values().stream().mapToLong(m -> m.selfBuffers().sharedHit()).sum()).as(sql)
                    .isEqualTo(plan.root().buffers().sharedHit());
            assertThat(total).as(sql).isLessThanOrEqualTo(plan.executionMs() + 0.5);
        }
    }
}
