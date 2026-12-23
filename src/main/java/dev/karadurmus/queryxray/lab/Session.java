package dev.karadurmus.queryxray.lab;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

/**
 * One connection with an open transaction that is never committed. Statements passed to {@link #execute} and
 * {@link #rows} are written by the application; visitor SQL only ever travels as a parameter of
 * {@link #explain}.
 */
public final class Session implements AutoCloseable {

    private final Connection connection;

    Session(Connection connection) {
        this.connection = connection;
    }

    void prepare(Duration statementTimeout) throws SQLException {
        connection.setAutoCommit(true);
        execute("SET TIME ZONE 'UTC'");
        // The quoting of constants in IndexExpression and the check in OneStatement rely on this.
        execute("SET standard_conforming_strings = on");
        execute("SET statement_timeout = " + statementTimeout.toMillis());
        connection.setAutoCommit(false);
    }

    /** Runs {@code xray.explain}, which has the server parse the statement and refuse anything but one query. */
    public String explain(String visitorSql, String options) {
        try (PreparedStatement statement = connection.prepareStatement("SELECT xray.explain(?, ?)")) {
            statement.setString(1, visitorSql);
            statement.setString(2, options);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public void execute(String sql) {
        OneStatement.require(sql);
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    /**
     * Runs one CREATE INDEX. The text travels as a bound parameter, so the driver cannot split it into several
     * messages, and is executed inside a PL/pgSQL function, where PostgreSQL does not allow COMMIT: whatever it
     * did could still only be rolled back.
     */
    void createIndex(String definition) {
        OneStatement.require(definition);
        rows("SELECT xray.build_index(?)", definition);
    }

    /** Every row of an application query, as strings. Parameters are bound as text. */
    public List<List<String>> rows(String sql, String... parameters) {
        OneStatement.require(sql);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                statement.setString(i + 1, parameters[i]);
            }
            try (ResultSet result = statement.executeQuery()) {
                int columns = result.getMetaData().getColumnCount();
                List<List<String>> rows = new ArrayList<>();
                while (result.next()) {
                    List<String> row = new ArrayList<>(columns);
                    for (int c = 1; c <= columns; c++) {
                        row.add(result.getString(c));
                    }
                    rows.add(row);
                }
                return rows;
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    /** Statements that PostgreSQL does not allow inside a transaction. */
    void executeOutsideTransaction(String sql) {
        try {
            connection.rollback();
            connection.setAutoCommit(true);
            execute(sql);
            connection.setAutoCommit(false);
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    public void rollback() {
        try {
            connection.rollback();
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    @Override
    public void close() {
        try (connection) {
            if (!connection.isClosed() && !connection.getAutoCommit()) {
                connection.rollback();
            }
        } catch (SQLException e) {
            throw translate(e);
        }
    }

    private static RuntimeException translate(SQLException e) {
        if (e instanceof PSQLException postgres) {
            ServerErrorMessage server = postgres.getServerErrorMessage();
            if (server != null) {
                return new QueryRejectedException(server.getMessage(), server.getSQLState());
            }
        }
        return new IllegalStateException("Database connection failed", e);
    }
}
