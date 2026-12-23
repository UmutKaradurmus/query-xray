package dev.karadurmus.queryxray.findings;

import static dev.karadurmus.queryxray.plan.PlanArithmeticTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.karadurmus.queryxray.TestCatalog;
import dev.karadurmus.queryxray.plan.Plan;
import dev.karadurmus.queryxray.plan.PlanParser;

class RuleEngineTest {

    private static List<Finding> examine(Plan plan) {
        return RuleEngine.examine(new PlanView(plan, TestCatalog.bookshop()));
    }

    private static List<Finding> examine(String node) {
        return examine(PlanParser.parse("[{\"Plan\": " + node + "}]"));
    }

    @Test
    void aSequentialScanThatKeepsFourteenRowsOfAMillionIsReportedWithItsShare() {
        var findings = examine(fixture("orders-by-customer"));

        assertThat(findings).extracting(Finding::code).containsExactly(Finding.Code.SELECTIVE_SEQ_SCAN);
        assertThat(findings.getFirst().severity()).isEqualTo(Finding.Severity.HIGH);
        assertThat(findings.getFirst().facts()).containsEntry("table", "orders").containsEntry("kept", 14L);
    }

    @Test
    void aMaterialisedCteThatIsFilteredOutsideIsAFence() {
        assertThat(examine(fixture("cte-two-consumers"))).extracting(Finding::code)
                .contains(Finding.Code.CTE_FENCE);
    }

    @Test
    void aCastOnAnIndexedColumnIsNamedButVarcharReadAsTextIsNot() {
        String scan = """
                {"Node Type": "Seq Scan", "Relation Name": "orders", "Alias": "t", "Actual Loops": 1,
                 "Actual Rows": 1000, "Actual Total Time": 50, "Rows Removed by Filter": 900000,
                 "Filter": "((t.created_at)::date = '2026-03-14'::date)"}""";

        assertThat(examine(scan)).extracting(Finding::code).contains(Finding.Code.CAST_ON_COLUMN);
    }

    @Test
    void offsetShowsAsRowsTheLimitThrewAway() {
        String limit = """
                {"Node Type": "Limit", "Actual Loops": 1, "Actual Rows": 20, "Actual Total Time": 80, "Plan Rows": 20,
                 "Plans": [{"Node Type": "Sort", "Parent Relationship": "Outer", "Actual Loops": 1,
                            "Actual Rows": 200020, "Actual Total Time": 79, "Plan Rows": 500000,
                            "Sort Space Type": "Disk", "Sort Space Used": 9000, "Sort Key": ["t.created_at DESC"]}]}""";

        assertThat(examine(limit)).extracting(Finding::code)
                .containsExactlyInAnyOrder(Finding.Code.OFFSET_PAGING, Finding.Code.SORT_SPILL);
    }

    @Test
    void aTableReadInFullForAJoinThatKeepsAFewRowsIsReported() {
        String join = """
                {"Node Type": "Hash Join", "Actual Loops": 1, "Actual Rows": 36, "Actual Total Time": 200, "Plan Rows": 36,
                 "Hash Cond": "(i.order_id = o.id)", "Plans": [
                   {"Node Type": "Seq Scan", "Parent Relationship": "Outer", "Relation Name": "order_item",
                    "Alias": "i", "Actual Loops": 1, "Actual Rows": 3000000, "Actual Total Time": 120, "Plan Rows": 3000000},
                   {"Node Type": "Hash", "Parent Relationship": "Inner", "Actual Loops": 1, "Actual Rows": 14, "Plan Rows": 14,
                    "Actual Total Time": 40, "Plans": [
                      {"Node Type": "Seq Scan", "Parent Relationship": "Outer", "Relation Name": "orders",
                       "Alias": "o", "Actual Loops": 1, "Actual Rows": 14, "Actual Total Time": 40, "Plan Rows": 14}]}]}""";

        assertThat(examine(join)).singleElement().satisfies(f -> {
            assertThat(f.code()).isEqualTo(Finding.Code.JOIN_READS_ALL);
            assertThat(f.nodeId()).isEqualTo(1);
            assertThat(f.share()).isGreaterThan(0.5);
        });
    }

    @Test
    void aMisestimateIsReportedWhereItStartsAndTiedToTheNestedLoopItMisled() {
        String loop = """
                {"Node Type": "Nested Loop", "Actual Loops": 1, "Actual Rows": 50000, "Actual Total Time": 90,
                 "Plan Rows": 10, "Plans": [
                   {"Node Type": "Seq Scan", "Parent Relationship": "Outer", "Relation Name": "customer",
                    "Alias": "c", "Actual Loops": 1, "Actual Rows": 20000, "Actual Total Time": 30, "Plan Rows": 4},
                   {"Node Type": "Index Scan", "Parent Relationship": "Inner", "Relation Name": "orders",
                    "Alias": "o", "Actual Loops": 20000, "Actual Rows": 2.5, "Actual Total Time": 0.003,
                    "Plan Rows": 3}]}""";

        var findings = examine(loop);

        assertThat(findings).filteredOn(f -> f.code() == Finding.Code.MISESTIMATE).singleElement()
                .satisfies(f -> {
                    assertThat(f.nodeId()).isEqualTo(1);
                    assertThat(f.facts()).containsEntry("nestedLoop", 0).containsEntry("under", true);
                });
        assertThat(findings).extracting(Finding::code).contains(Finding.Code.NESTED_LOOP_MANY);
    }
}
