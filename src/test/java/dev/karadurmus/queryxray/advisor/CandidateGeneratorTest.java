package dev.karadurmus.queryxray.advisor;

import static dev.karadurmus.queryxray.plan.PlanArithmeticTest.fixture;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.karadurmus.queryxray.TestCatalog;
import dev.karadurmus.queryxray.plan.PlanParser;

class CandidateGeneratorTest {

    private final CandidateGenerator generator = new CandidateGenerator(TestCatalog.bookshop());

    private List<String> ddl(String name) {
        return generator.candidates(fixture(name).root()).stream().map(IndexCandidate::ddl).toList();
    }

    private List<String> ddlFor(String planNode) {
        return generator.candidates(PlanParser.parse("[{\"Plan\": " + planNode + "}]").root()).stream()
                .map(IndexCandidate::ddl).toList();
    }

    private static String scan(String table, String filter) {
        return """
                {"Node Type": "Seq Scan", "Schema": "bookshop", "Relation Name": "%s", "Alias": "t",
                 "Filter": "%s"}""".formatted(table, filter);
    }

    @Test
    void equalityColumnsComeBeforeTheRangeColumn() {
        assertThat(ddlFor(scan("orders",
                "((t.created_at > '2026-01-01'::date) AND (t.customer_id = 7))")))
                .contains("CREATE INDEX ON bookshop.orders (customer_id)",
                        "CREATE INDEX ON bookshop.orders (customer_id, created_at)")
                .noneMatch(d -> d.contains("(created_at, customer_id)"));
    }

    @Test
    void equalityColumnsComeBeforeTheOrderByColumns() {
        assertThat(ddl("orders-by-customer"))
                .contains("CREATE INDEX ON bookshop.orders (customer_id, created_at DESC)",
                        "CREATE INDEX ON bookshop.orders (customer_id)");
    }

    @Test
    void aConditionOnAColumnWithFewValuesCanBecomeAPartialIndex() {
        String sort = """
                {"Node Type": "Sort", "Sort Key": ["t.total DESC"], "Plans": [%s]}"""
                .formatted(scan("orders", "(t.status = 'pending'::text)").replace("\"Seq Scan\",",
                        "\"Seq Scan\", \"Parent Relationship\": \"Outer\","));

        assertThat(ddlFor(sort)).contains("CREATE INDEX ON bookshop.orders (status, total DESC)",
                "CREATE INDEX ON bookshop.orders (total DESC) WHERE status = 'pending'::text");
    }

    @Test
    void aFunctionOfAColumnIsIndexedAsAnExpression() {
        assertThat(ddlFor(scan("customer", "(lower(t.email) = 'x'::text)")))
                .containsExactly("CREATE INDEX ON bookshop.customer ((lower(email)))");
    }

    @Test
    void aPrefixSearchNeedsThePatternOperatorClass() {
        assertThat(ddlFor(scan("book", "(t.title ~~ 'The %'::text)")))
                .containsExactly("CREATE INDEX ON bookshop.book (title text_pattern_ops)");
        assertThat(ddlFor(scan("book", "(t.title ~~ '%end'::text)"))).isEmpty();
    }

    @Test
    void aRangeOnAColumnThatFollowsTheRowOrderAlsoGetsABrinCandidate() {
        assertThat(ddlFor(scan("review", "(t.created_at >= '2026-01-01'::date)")))
                .contains("CREATE INDEX ON bookshop.review (created_at)",
                        "CREATE INDEX ON bookshop.review USING brin (created_at)");
    }

    /** The join column alone must not push the constant condition out of the first position. */
    @Test
    void joinColumnsFollowTheConstantConditions() {
        assertThat(ddl("correlated-misestimate"))
                .contains("CREATE INDEX ON bookshop.orders (customer_id)",
                        "CREATE INDEX ON bookshop.customer (city, country)",
                        "CREATE INDEX ON bookshop.customer (city, country, id)")
                .noneMatch(d -> d.contains("customer (id,"));
    }

    @Test
    void doesNotProposeWhatAlreadyExists() {
        assertThat(ddlFor(scan("orders", "(t.created_at > '2026-01-01'::date)")))
                .noneMatch(d -> d.equals("CREATE INDEX ON bookshop.orders (created_at)"))
                .noneMatch(d -> d.contains("brin"));
    }

    @Test
    void smallTablesAreLeftAlone() {
        assertThat(ddlFor(scan("city", "(t.name = 'Izmir'::text)"))).isEmpty();
    }
}
