package dev.karadurmus.queryxray.advisor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.karadurmus.queryxray.condition.ConditionParser;

class IndexExpressionTest {

    private static final Set<String> COLUMNS = Set.of("email", "created_at", "total", "Odd \"name\"");

    private static Optional<String> checked(String deparsed) {
        return ConditionParser.parse(deparsed)
                .flatMap(e -> IndexExpression.from(e,
                        c -> Optional.of(c.name()).filter(COLUMNS::contains)))
                .map(IndexExpression::sql);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '#', quoteCharacter = '`', value = {
            "lower(c.email) # lower(email)",
            "(created_at)::date # created_at::date",
            "EXTRACT(year FROM orders.created_at) # EXTRACT(year FROM created_at)",
            "date_trunc('day'::text, created_at) # date_trunc('day'::text, created_at)",
            "(total * '-2'::integer) # (total * '-2'::integer)",
            "(total - -2) # (total - (-2))",
            "btrim(email, ''';--'::text) # btrim(email, ''';--'::text)",
            "lower(\"Odd \"\"name\"\"\") # lower(\"Odd \"\"name\"\"\")",
    })
    void writesOutWhatItUnderstood(String deparsed, String written) {
        assertThat(checked(deparsed)).hasValue(written);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "lower(no_such_column)",
            "pg_read_file(email)",
            "set_config(email, 'x'::text, false)",
            "\"lower\"(email)",
            "(email)::regclass",
            "(email)::\"text\"",
            "(total ^ 2)",
            "EXTRACT(nothing FROM created_at)",
            "EXTRACT(\"year\" FROM created_at)",
            "lower(E'a'::text)",
            "lower($1)",
            "lower((InitPlan 1).col1)",
            "lower(CURRENT_DATE)",
            "lower(email); DROP TABLE orders",
            "lower(email)) WHERE true",
    })
    void hasNoFormForAnythingElse(String deparsed) {
        assertThat(checked(deparsed)).isEmpty();
    }

    @Test
    void theNodesThemselvesRefuseWhatIsNotAConstant() {
        assertThatThrownBy(() -> new IndexExpression.Numeric("1); DROP TABLE orders; --"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new IndexCandidate.Key("email", null, false, "x); DROP"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new IndexExpression.Text("a'; --").sql()).isEqualTo("'a''; --'");
    }
}
