package dev.karadurmus.queryxray.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import dev.karadurmus.queryxray.DatabaseState;
import dev.karadurmus.queryxray.DatabaseTest;
import tools.jackson.databind.JsonNode;

/**
 * Index definitions are derived from the text of the visitor's own query and built by the table owner. Nothing
 * in that text may ever become a statement.
 *
 * <p>The equality on customer_id in many of these gives the advisor an index it will certainly want to build,
 * with the hostile part beside it, and matches no row, so the query itself never evaluates the hostile part.
 */
class InjectionTest extends DatabaseTest {

    /** What an injected statement would try to do; COMMIT lets it outlive the proof's rollback. */
    private static final String PAYLOAD = "; COMMIT; CREATE TABLE bookshop.pwned(x int); COMMIT; --";

    @Autowired
    private Environment environment;

    private List<String> database() throws Exception {
        return DatabaseState.read(environment.getProperty("spring.datasource.url"));
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    private static String identifier(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static String ordersWhere(String condition) {
        return "SELECT id FROM orders WHERE customer_id = -1 AND " + condition;
    }

    static Stream<Arguments> hostile() {
        String quote = "'" + PAYLOAD;
        // The review's finding: the deparser prints the field of EXTRACT as it is.
        String field = "\"x', NULL::timestamp)))" + PAYLOAD + "\"";
        return Stream.of(
                Arguments.of("EXTRACT field", ordersWhere(
                        "EXTRACT(" + literal(field) + " FROM created_at) = 1")),
                Arguments.of("EXTRACT field without quotes", ordersWhere(
                        "EXTRACT(" + literal("year FROM created_at))) " + PAYLOAD) + " FROM created_at) = 1")),
                Arguments.of("EXTRACT field, expression alone",
                        "SELECT id FROM orders WHERE id < 0 AND EXTRACT(" + literal(field) + " FROM created_at) = 1"),
                Arguments.of("date_part argument", ordersWhere(
                        "date_part(" + literal(quote) + ", created_at) = 1")),
                Arguments.of("literal in a partial index", "SELECT * FROM orders WHERE status = " + literal(quote)
                        + " AND customer_id = 5"),
                Arguments.of("literal ending in a backslash", "SELECT * FROM orders WHERE status = "
                        + literal("a\\") + " AND customer_id = 5 AND total > 1"),
                Arguments.of("literal in an expression",
                        "SELECT id FROM customer WHERE btrim(email, " + literal(quote) + ") = 'a'"),
                Arguments.of("literal concatenated",
                        "SELECT id FROM customer WHERE email || " + literal(quote) + " = 'a'"),
                Arguments.of("escape string", "SELECT * FROM orders WHERE customer_id = 5 AND status = E'\\'"
                        + PAYLOAD + "'"),
                Arguments.of("escape string in an expression",
                        "SELECT id FROM customer WHERE btrim(email, E'\\\\\\'" + PAYLOAD + "') = 'a'"),
                Arguments.of("dollar quoting", "SELECT * FROM orders WHERE customer_id = 5 AND status = $q$" + quote
                        + "$q$"),
                Arguments.of("dollar quoting in an expression",
                        "SELECT id FROM customer WHERE btrim(email, $$" + quote + "$$) = 'a'"),
                Arguments.of("cast type", ordersWhere("total::" + identifier("numeric)" + PAYLOAD) + " = 1")),
                Arguments.of("function name", "SELECT id FROM customer WHERE " + identifier("lower(email))" + PAYLOAD)
                        + "(email) = 'a'"),
                Arguments.of("operator", ordersWhere("total OPERATOR(pg_catalog.^) 2 = 4")),
                Arguments.of("table alias", "SELECT * FROM orders AS " + identifier("o'))" + PAYLOAD) + " WHERE "
                        + identifier("o'))" + PAYLOAD) + ".customer_id = 5 AND " + identifier("o'))" + PAYLOAD)
                        + ".status = 'pending'"),
                Arguments.of("table alias in an expression", "SELECT id FROM customer AS " + identifier(quote)
                        + " WHERE lower(" + identifier(quote) + ".email) = 'a'"),
                Arguments.of("quoted identifier", "SELECT * FROM (SELECT id, customer_id AS " + identifier(quote)
                        + " FROM orders) s WHERE s." + identifier(quote) + " = 5"),
                Arguments.of("output column name", "SELECT status AS " + identifier(quote)
                        + " FROM orders WHERE customer_id = 5 ORDER BY 1"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hostile")
    void hostileTextNeverBecomesAStatement(String name, String sql) throws Exception {
        List<String> before = database();

        Answer answer = analyze(sql);

        assertThat(database()).as(answer.body()).isEqualTo(before);
        // Refused by the parser or by the database while planning, or analysed to the end. Never a failure.
        assertThat(answer.status()).as(answer.body()).isIn(200, 422);
        if (answer.status() == 200) {
            assertThat(answer.events()).extracting(Event::name).as(answer.body()).endsWith("done");
        }
        for (String ddl : definitions(answer)) {
            // With quoted strings and names taken out, a definition holds nothing of the payload.
            assertThat(ddl.replaceAll("'[^']*'|\"[^\"]*\"", "")).as(ddl)
                    .startsWith("CREATE INDEX ON bookshop.")
                    .doesNotContain(";", "--", "$", "pwned", "COMMIT", "'", "\"");
        }
    }

    /** The candidates the advisor wanted, both in the search and in the proofs. */
    private static List<String> definitions(Answer answer) {
        List<String> definitions = new ArrayList<>();
        if (answer.status() == 200) {
            for (Event event : answer.events()) {
                collect(event.data(), definitions);
            }
        }
        return definitions;
    }

    private static void collect(JsonNode node, List<String> into) {
        node.propertyStream().filter(p -> p.getKey().equals("ddl") && p.getValue().isString())
                .forEach(p -> into.add(p.getValue().asString()));
        node.valueStream().forEach(child -> collect(child, into));
    }

    @Test
    void aHostileConstantStillGetsItsPartialIndexWithTheConstantQuoted() {
        Answer answer = analyze("SELECT * FROM orders WHERE status = " + literal("'" + PAYLOAD)
                + " AND customer_id = 5");

        assertThat(definitions(answer))
                .contains("CREATE INDEX ON bookshop.orders (customer_id) WHERE status = "
                        + literal("'" + PAYLOAD) + "::text");
    }

    @Test
    void aHostileConstantStillGetsItsExpressionIndexWithTheConstantQuoted() {
        Answer answer = analyze("SELECT id FROM customer WHERE btrim(email, " + literal("'" + PAYLOAD) + ") = 'a'");

        assertThat(definitions(answer))
                .contains("CREATE INDEX ON bookshop.customer ((btrim(email, " + literal("'" + PAYLOAD) + "::text)))");
        assertThat(answer.events()).extracting(Event::name).contains("proof");
    }

    @Test
    void theUsefulCandidatesAreStillOffered() {
        assertThat(definitions(analyze("SELECT id FROM customer WHERE lower(email) = 'reader4210@example.org'")))
                .contains("CREATE INDEX ON bookshop.customer ((lower(email)))");
        assertThat(definitions(analyze("SELECT id, total FROM orders WHERE status = 'pending' "
                + "ORDER BY created_at DESC LIMIT 20")))
                .anyMatch(d -> d.startsWith("CREATE INDEX ON bookshop.orders (")
                        && d.endsWith("WHERE status = 'pending'::text"));
        assertThat(definitions(analyze("SELECT id FROM book WHERE EXTRACT(year FROM published_on) = 2001")))
                .contains("CREATE INDEX ON bookshop.book ((EXTRACT(year FROM published_on)))");
    }
}
