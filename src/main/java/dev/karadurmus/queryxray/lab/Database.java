package dev.karadurmus.queryxray.lab;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;

import dev.karadurmus.queryxray.config.XrayProperties;

/**
 * Opens a fresh connection for every piece of work instead of borrowing from the pool: whatever a visitor's
 * statement leaves in its session (settings, hypothetical indexes, locks) disappears with the connection.
 */
@Component
public class Database {

    private final DataSourceProperties reader;
    private final XrayProperties properties;

    Database(DataSourceProperties reader, XrayProperties properties) {
        this.reader = reader;
        this.properties = properties;
    }

    /** May only read the demo tables. */
    public Session reader() {
        return open(reader.determineUsername(), reader.determinePassword());
    }

    /** May build indexes; used only in transactions that are rolled back. */
    Session owner() {
        return open(properties.ownerUsername(), properties.ownerPassword());
    }

    private Session open(String user, String password) {
        Properties login = new Properties();
        login.setProperty("user", user);
        login.setProperty("password", password);
        login.setProperty("ApplicationName", "query-xray");
        try {
            Session session = new Session(DriverManager.getConnection(reader.determineUrl(), login));
            session.prepare(properties.queryTimeout());
            return session;
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot connect to the demo database as " + user, e);
        }
    }
}
