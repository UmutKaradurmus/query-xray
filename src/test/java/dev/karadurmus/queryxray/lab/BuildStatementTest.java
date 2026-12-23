package dev.karadurmus.queryxray.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import dev.karadurmus.queryxray.DatabaseState;
import dev.karadurmus.queryxray.DatabaseTest;

/** The two layers under the renderer: what reaches the database is one statement, and it cannot commit. */
class BuildStatementTest extends DatabaseTest {

    private static final String TWO = "CREATE INDEX ON bookshop.author (name); CREATE TABLE bookshop.pwned(x int)";

    @Autowired
    private Database database;

    @Autowired
    private Environment environment;

    private String url() {
        return environment.getProperty("spring.datasource.url");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            TWO,
            "SELECT 1; SELECT 2",
            "SELECT 1;",
            "SELECT 1 -- ; SELECT 2",
            "SELECT 1 /* */",
            "SELECT $$a$$",
            "SELECT E'\\'; SELECT 2; --'",
            "SELECT 'a'''; SELECT 2",
            "SELECT \"a\"\"\"; SELECT 2",
            "SELECT 'unclosed",
    })
    void refusesAnythingThatCouldBeTwoStatements(String sql) {
        assertThatThrownBy(() -> OneStatement.require(sql)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT 'a; -- $1 /* b'",
            "SELECT 'it''s; fine' AS \"x;\"\"y\"",
            "SELECT 'a\\'",
            "CREATE INDEX ON bookshop.customer ((btrim(email, ''';--'::text)))",
            "SELECT hypopg_relation_size(?::oid)",
    })
    void acceptsOneStatementWhateverItsStringsHold(String sql) {
        OneStatement.require(sql);
    }

    /** The reason for the check: the driver splits a string at semicolons, also in a prepared statement. */
    @Test
    void theDriverWouldRunBothOfTwoStatements() throws SQLException {
        try (var connection = DriverManager.getConnection(url(), "xray_owner", "xray_owner");
                var statement = connection.prepareStatement("SELECT 1; SELECT 2")) {
            assertThat(statement.execute()).isTrue();
            assertThat(statement.getMoreResults()).isTrue();
        }
    }

    @Test
    void theSessionSendsNeitherAsAStatementNorAsADefinition() throws SQLException {
        List<String> before = DatabaseState.read(url());

        try (Session session = database.owner()) {
            assertThatThrownBy(() -> session.execute(TWO)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> session.rows(TWO)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> session.createIndex(TWO)).isInstanceOf(IllegalStateException.class);
        }

        assertThat(DatabaseState.read(url())).isEqualTo(before);
    }

    /** Even with the check gone, a definition is run where PostgreSQL does not let anything commit. */
    @Test
    void nothingRunByTheBuildFunctionCanCommit() throws SQLException {
        List<String> before = DatabaseState.read(url());

        try (var connection = DriverManager.getConnection(url(), "xray_owner", "xray_owner")) {
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement("SELECT xray.build_index(?)")) {
                statement.setString(1, TWO + "; COMMIT");
                assertThatThrownBy(statement::execute).isInstanceOf(SQLException.class)
                        .hasMessageContaining("transaction");
            }
            connection.rollback();
        }

        assertThat(DatabaseState.read(url())).isEqualTo(before);
    }

    @Test
    void theReaderCannotCallTheBuildFunction() throws SQLException {
        try (var connection = DriverManager.getConnection(url(), "xray_reader", "xray_reader");
                var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute("SELECT xray.build_index('SELECT 1')"))
                    .hasMessageContaining("permission denied");
        }
    }
}
