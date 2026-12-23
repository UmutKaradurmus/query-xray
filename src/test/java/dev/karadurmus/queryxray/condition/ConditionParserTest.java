package dev.karadurmus.queryxray.condition;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConditionParserTest {

    @Test
    void splitsAConjunctionIntoItsTerms() {
        var terms = ConditionParser.conjuncts("((orders.status = 'pending'::text) AND "
                + "(orders.created_at > '2026-01-01 00:00:00+00'::timestamp with time zone))");

        assertThat(terms).hasSize(2);
        assertThat(terms.getFirst()).isEqualTo(new Expr.Binary("=", new Expr.Column("orders", "status"),
                new Expr.Cast(new Expr.Literal("'pending'"), "text")));
        assertThat(((Expr.Cast) ((Expr.Binary) terms.get(1)).right()).type()).isEqualTo("timestamp with time zone");
    }

    @Test
    void understandsFunctionsOnColumnsAndRendersThemWithoutTheAlias() {
        var term = (Expr.Binary) ConditionParser.parse("(lower(c.email) = 'a@b.c'::text)").orElseThrow();

        assertThat(term.left()).isEqualTo(new Expr.Call("lower", java.util.List.of(new Expr.Column("c", "email"))));
        assertThat(term.left().sql()).isEqualTo("lower(email)");
    }

    @Test
    void understandsInListsNullTestsAndNegation() {
        assertThat(ConditionParser.parse("(r.book_id = ANY ('{1,2}'::bigint[]))").orElseThrow())
                .isInstanceOf(Expr.AnyOf.class);
        assertThat(ConditionParser.parse("(o.total IS NOT NULL)").orElseThrow())
                .isEqualTo(new Expr.IsNull(new Expr.Column("o", "total"), true));
        assertThat(ConditionParser.parse("(NOT o.flag)").orElseThrow())
                .isEqualTo(new Expr.Not(new Expr.Column("o", "flag")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "(orders.total > (InitPlan 1).col1)",
            "((o.created_at)::date = '2026-03-14'::date)",
            "((c.city)::text ~~ 'Iz%'::text)",
            "(date_part('year'::text, o.created_at) = '2026'::double precision)",
            "(EXTRACT(year FROM o.created_at) = '2026'::numeric)",
            "((\"Odd\".\"Name\" = 'it''s'::text) OR (a.x > '-5'::integer))",
            "(b.id = ANY ((hashed SubPlan 1).col1))" })
    void readsWhatPostgresqlPrints(String condition) {
        assertThat(ConditionParser.parse(condition)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = { "(a.x = ", "a.x = 1) AND (", "(a.x = ARRAY[1, 2]) ;", "" })
    void admitsDefeatRatherThanGuessing(String condition) {
        assertThat(ConditionParser.parse(condition)).isEmpty();
        assertThat(ConditionParser.conjuncts(condition)).isEmpty();
    }
}
