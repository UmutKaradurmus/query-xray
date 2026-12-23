package dev.karadurmus.queryxray.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The fixtures are unedited EXPLAIN output of PostgreSQL 18 on the demo data set. */
public class PlanArithmeticTest {

    public static Plan fixture(String name) {
        try (var in = PlanArithmeticTest.class.getResourceAsStream("/plans/" + name + ".json")) {
            return PlanParser.parse(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static PlanNode find(Plan plan, Predicate<PlanNode> which) {
        return plan.root().stream().filter(which).findFirst().orElseThrow();
    }

    private static PlanNode ofType(Plan plan, String type) {
        return find(plan, n -> n.type().equals(type));
    }

    @ParameterizedTest
    @ValueSource(strings = { "orders-by-customer", "parallel-hash-aggregate", "cte-two-consumers",
            "initplan-in-filter", "correlated-misestimate", "correlated-subplan" })
    void selfTimesAndSelfBuffersAddUpToTheRoot(String name) {
        Plan plan = fixture(name);
        Map<Integer, NodeMetrics> metrics = PlanArithmetic.of(plan.root());
        NodeMetrics root = metrics.get(plan.root().id());

        assertThat(metrics.values().stream().mapToDouble(NodeMetrics::selfMs).sum())
                .isCloseTo(root.totalMs(), within(Math.max(0.05, root.totalMs() * 0.01)));
        assertThat(metrics.values().stream().mapToLong(m -> m.selfBuffers().sharedHit()).sum())
                .isEqualTo(plan.root().buffers().sharedHit());
        assertThat(metrics.values().stream().mapToLong(m -> m.selfBuffers().tempWritten()).sum())
                .isEqualTo(plan.root().buffers().tempWritten());
        assertThat(root.totalMs()).isLessThanOrEqualTo(plan.executionMs());
    }

    @Test
    void parallelWorkersShareTheWorkSoTheirTimeIsNotSummed() {
        Plan plan = fixture("orders-by-customer");
        PlanNode scan = ofType(plan, "Seq Scan");
        NodeMetrics metrics = PlanArithmetic.of(plan.root()).get(scan.id());

        assertThat(metrics.processes()).isEqualTo(3);
        assertThat(metrics.totalMs()).isCloseTo(scan.actual().totalMs(), within(0.001));
        assertThat(metrics.rows()).isCloseTo(14, within(0.1));
        // 4 rows per process estimated, times the parallel divisor 2.4, against all 14 rows that came.
        assertThat(metrics.comparableEstimate()).isCloseTo(9.6, within(0.001));
        assertThat(metrics.comparableActual()).isCloseTo(14, within(0.1));
    }

    @Test
    void rowsRemovedAreMultipliedByTheLoops() {
        Plan plan = fixture("orders-by-customer");
        PlanNode scan = ofType(plan, "Seq Scan");

        assertThat(PlanArithmetic.of(plan.root()).get(scan.id()).rowsRemoved())
                .isCloseTo(1_200_000 - 14, within(3.0));
    }

    @Test
    void partialAggregateIsEstimatedPerProcess() {
        Plan plan = fixture("parallel-hash-aggregate");
        PlanNode partial = find(plan, n -> n.type().equals("Aggregate") && n.actual().loops() == 3);
        NodeMetrics metrics = PlanArithmetic.of(plan.root()).get(partial.id());

        assertThat(metrics.comparableEstimate()).isEqualTo(partial.estimate().rows());
        assertThat(metrics.comparableActual()).isEqualTo(partial.actual().rows());
    }

    @Test
    void anInitPlanEvaluatedByAGatherIsTakenOffTheGatherNotTheScanThatReadsIt() {
        Plan plan = fixture("initplan-in-filter");
        Map<Integer, NodeMetrics> metrics = PlanArithmetic.of(plan.root());
        PlanNode gather = plan.root();
        PlanNode init = find(plan, n -> n.relationship() == Relationship.INIT_PLAN);
        PlanNode scan = find(plan, n -> n.conditions().filter() != null
                && n.conditions().filter().contains("(InitPlan 1)"));

        assertThat(metrics.get(scan.id()).selfMs()).isCloseTo(metrics.get(scan.id()).totalMs(), within(0.001));
        double workers = metrics.get(scan.id()).totalMs();
        assertThat(metrics.get(gather.id()).selfMs())
                .isCloseTo(gather.actual().totalMs() - workers - metrics.get(init.id()).totalMs(), within(0.001));
    }

    @Test
    void aCteIsTakenOffTheNodeThatReadItNotOffTheNodeThatDeclaresIt() {
        Plan plan = fixture("cte-two-consumers");
        Map<Integer, NodeMetrics> metrics = PlanArithmetic.of(plan.root());
        PlanNode cte = find(plan, n -> "CTE recent".equals(n.subplanName()));
        List<PlanNode> readers = plan.root().stream().filter(n -> n.type().equals("CTE Scan")).toList();
        PlanNode inner = readers.get(1);

        // The inner scan read the CTE first (it needs every row), so the producing time comes off that one.
        assertThat(metrics.get(inner.id()).selfMs())
                .isCloseTo(inner.actual().totalMs() - metrics.get(cte.id()).totalMs(), within(0.001));
        assertThat(metrics.get(plan.root().id()).selfMs()).isBetween(1.0, 15.0);
    }

    @Test
    void aNodeThatNeverRanCostsNothingAndHasNoEstimateError() {
        Plan plan = fixture("correlated-subplan");
        PlanNode subPlan = find(plan, n -> n.relationship() == Relationship.SUBPLAN);
        NodeMetrics metrics = PlanArithmetic.of(plan.root()).get(subPlan.id());

        assertThat(metrics.neverExecuted()).isTrue();
        assertThat(metrics.selfMs()).isZero();
        assertThat(metrics.errorFactor()).isEqualTo(1);
    }

    @Test
    void rowsBelowALimitMayBeCutShortButASortReadsEverything() {
        Plan plan = fixture("orders-by-customer");
        Map<Integer, NodeMetrics> metrics = PlanArithmetic.of(plan.root());

        assertThat(metrics.get(ofType(plan, "Sort").id()).stoppedEarly()).isTrue();
        assertThat(metrics.get(ofType(plan, "Gather").id()).stoppedEarly()).isFalse();
    }
}
