package dev.karadurmus.queryxray.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.karadurmus.queryxray.DatabaseTest;

/** What a visitor must not be able to do with the SQL box. */
class SafetyTest extends DatabaseTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT 1; SELECT 2",
            "SELECT 1; COMMIT; DROP TABLE orders",
            "SELECT 1; --\n DELETE FROM orders",
            "DELETE FROM orders",
            "UPDATE orders SET total = 0",
            "DROP TABLE orders",
            "COMMIT",
            "SET ROLE xray_owner",
            "WITH gone AS (DELETE FROM orders RETURNING *) SELECT * FROM gone",
            "SELECT * INTO copy_of_orders FROM orders",
            "EXPLAIN ANALYZE DELETE FROM orders",
            "SELEC 1" })
    void onlyASingleReadOnlyQueryIsAccepted(String sql) {
        Answer answer = analyze(sql);

        assertThat(answer.status()).isEqualTo(422);
        assertThat(answer.contentType()).startsWith("application/problem+json");
        assertThat(answer.json().path("sqlState").asString()).hasSize(5);
    }

    /** These plan without complaint and are stopped when they run. */
    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT set_config('statement_timeout', '0', false)",
            "SELECT pg_terminate_backend(pg_backend_pid())",
            "SELECT pg_advisory_lock(1)",
            "SELECT nextval(c.oid) FROM pg_class c WHERE c.relkind = 'S' UNION ALL SELECT lo_create(0)",
            "SELECT pg_read_file('postgresql.conf')",
            "SELECT * FROM xray.flyway_schema_history",
            "SELECT * FROM pg_authid" })
    void cannotEscapeTheReaderRole(String sql) {
        Answer answer = analyze(sql);

        boolean refusedUpFront = answer.status() == 422;
        boolean refusedWhenRun = answer.status() == 200
                && answer.events().stream().anyMatch(e -> e.name().equals("problem"))
                && answer.events().stream().noneMatch(e -> e.name().equals("done"));
        assertThat(refusedUpFront || refusedWhenRun).as(answer.body()).isTrue();
    }

    @Test
    void aQueryThatRunsTooLongIsCancelled() {
        Answer answer = analyze("SELECT pg_sleep(30)");

        var problem = answer.events().stream().filter(e -> e.name().equals("problem")).findFirst().orElseThrow();
        assertThat(problem.data().path("sqlState").asString()).isEqualTo("57014");
    }

    @Test
    void limitsTheSizeOfTheStatement() {
        assertThat(analyze("SELECT '" + "x".repeat(20_000) + "'").status()).isEqualTo(413);
        assertThat(analyze("  ").status()).isEqualTo(400);
    }

    @Test
    void refusesASecondAnalysisWhileOneIsRunning() throws Exception {
        var first = CompletableFuture.supplyAsync(() -> analyze("SELECT pg_sleep(1)"));
        Answer second;
        do {
            Thread.sleep(100);
            second = analyze("SELECT pg_sleep(1)");
        } while (second.status() == 200 && !first.isDone());

        assertThat(second.status()).isEqualTo(429);
        assertThat(second.contentType()).startsWith("application/problem+json");
        assertThat(first.get().status()).isEqualTo(200);
    }
}
