package dev.karadurmus.queryxray;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Everything an escaped statement would change: relations and their owners, functions, roles and row counts. */
public final class DatabaseState {

    private static final List<String> QUERIES = List.of(
            "SELECT concat_ws(' ', c.relkind::text, c.oid::regclass::text, c.relowner::regrole::text, c.relacl::text) "
                    + "FROM pg_class c WHERE c.relnamespace::regnamespace::text IN ('bookshop', 'xray', 'public') "
                    + "ORDER BY 1",
            "SELECT p.oid::regprocedure::text FROM pg_proc p "
                    + "WHERE p.pronamespace::regnamespace::text IN ('bookshop', 'xray', 'public') ORDER BY 1",
            "SELECT nspname::text FROM pg_namespace WHERE nspname NOT LIKE 'pg!_%' ESCAPE '!' ORDER BY 1",
            "SELECT concat_ws(' ', rolname, rolsuper, rolcreaterole, rolconfig::text) FROM pg_roles ORDER BY 1",
            "SELECT concat_ws(' ', (SELECT count(*) FROM author), (SELECT count(*) FROM book), "
                    + "(SELECT count(*) FROM customer), (SELECT count(*) FROM orders), "
                    + "(SELECT count(*) FROM order_item), (SELECT count(*) FROM review))");

    private DatabaseState() {
    }

    public static List<String> read(String url) throws SQLException {
        List<String> state = new ArrayList<>();
        try (var connection = DriverManager.getConnection(url, "xray_owner", "xray_owner");
                var statement = connection.createStatement()) {
            for (String query : QUERIES) {
                try (var result = statement.executeQuery(query)) {
                    while (result.next()) {
                        state.add(result.getString(1));
                    }
                }
            }
        }
        return state;
    }
}
