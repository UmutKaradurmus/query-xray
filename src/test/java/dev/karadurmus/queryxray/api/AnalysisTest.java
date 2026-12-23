package dev.karadurmus.queryxray.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import dev.karadurmus.queryxray.DatabaseTest;
import tools.jackson.databind.JsonNode;

/** The whole path: measure, explain, search, build for real, roll back. */
class AnalysisTest extends DatabaseTest {

    @Autowired
    private Environment environment;

    private JsonNode only(List<Event> events, String name) {
        return events.stream().filter(e -> e.name().equals(name)).findFirst().orElseThrow().data();
    }

    private List<JsonNode> proofs(List<Event> events) {
        return events.stream().filter(e -> e.name().equals("proof")).map(Event::data).toList();
    }

    private String scalar(String sql) throws Exception {
        try (var connection = DriverManager.getConnection(environment.getProperty("spring.datasource.url"),
                "xray_owner", "xray_owner");
                var result = connection.createStatement().executeQuery(sql)) {
            result.next();
            return result.getString(1);
        }
    }

    @Test
    void provesAnIndexAndLeavesTheDatabaseAsItWas() throws Exception {
        String indexes = "SELECT count(*) FROM pg_indexes WHERE schemaname = 'bookshop'";
        String rows = "SELECT count(*) FROM orders";
        String indexesBefore = scalar(indexes);
        String rowsBefore = scalar(rows);

        Answer answer = analyze(
                "SELECT id, total FROM orders WHERE customer_id = 42 ORDER BY total DESC LIMIT 20");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.contentType()).startsWith("text/event-stream");
        List<Event> events = answer.events();
        assertThat(only(events, "baseline").path("findings").path(0).path("code").asString())
                .isEqualTo("SELECTIVE_SEQ_SCAN");
        JsonNode best = proofs(events).getFirst();
        assertThat(best.path("ddl").path(0).asString()).startsWith("CREATE INDEX ON bookshop.orders (customer_id");
        assertThat(best.path("used").asBoolean()).isTrue();
        assertThat(best.path("verdict").asString()).isEqualTo("FASTER");
        assertThat(best.path("sizeBytes").asLong()).isPositive();
        assertThat(best.path("insert").path("medianMs").asDouble()).isPositive();
        assertThat(best.path("plan").path("timing").path("runsMs").size()).isEqualTo(3);
        assertThat(only(events, "done").path("server").path("server_version").asString()).startsWith("18");

        assertThat(scalar(indexes)).isEqualTo(indexesBefore);
        assertThat(scalar(rows)).isEqualTo(rowsBefore);
    }

    @Test
    void buildsAnExpressionIndexAndGivesItStatistics() {
        var events = analyze("SELECT id FROM customer WHERE lower(email) = 'nobody@example.com'").events();

        JsonNode proof = proofs(events).getFirst();
        assertThat(proof.path("ddl").path(0).asString()).contains("lower(email)");
        assertThat(proof.path("used").asBoolean()).isTrue();
        assertThat(proof.path("plan").path("root").path("index").asString()).startsWith("new: customer");
    }

    @Test
    void saysSoWhenNoIndexCanBeBuiltForTheCondition() {
        var events = analyze("SELECT count(*) FROM orders WHERE created_at::date = date '2025-03-14'").events();

        assertThat(only(events, "search").path("candidates").path(0).path("error").asString())
                .contains("IMMUTABLE");
        assertThat(proofs(events)).isEmpty();
        assertThat(only(events, "done")).isNotNull();
    }

    @Test
    void offersTheCuratedQueries() {
        JsonNode queries = get("/api/queries").json();

        assertThat(queries.size()).isBetween(10, 12);
        queries.forEach(q -> {
            assertThat(q.path("title").path("tr").asString()).isNotBlank();
            assertThat(q.path("lesson").path("en").asString()).isNotBlank();
        });
    }

    @Test
    void reportsHealth() {
        assertThat(get("/actuator/health").json().path("status").asString()).isEqualTo("UP");
    }
}
