package dev.karadurmus.queryxray.lab;

import java.util.ArrayList;
import java.util.List;

import dev.karadurmus.queryxray.catalog.Table;
import dev.karadurmus.queryxray.condition.Identifiers;

/**
 * What an index costs on writes: the time to insert a few thousand realistic rows (copies of existing ones with
 * new ids), each attempt rolled back. Foreign key checks are included on both sides of the comparison.
 */
final class WriteProbe {

    private static final int RUNS = 7;

    private WriteProbe() {
    }

    /** Milliseconds per run, within the session's current transaction. Every demo table has a bigint id. */
    static List<Double> insertMs(Session session, Table table, int rows) {
        String target = Identifiers.quote(table.schema()) + "." + Identifiers.quote(table.name());
        String columns = String.join(", ", table.columns().keySet().stream()
                .map(c -> c.equals("id") ? "id + 1000000000" : Identifiers.quote(c)).toList());
        session.execute("DROP TABLE IF EXISTS pg_temp.xray_probe");
        session.execute("CREATE TEMP TABLE xray_probe AS SELECT " + columns + " FROM " + target + " WHERE id % "
                + Math.max(1, table.rows() / rows) + " = 0 LIMIT " + rows);

        List<Double> times = new ArrayList<>();
        for (int run = 0; run <= RUNS; run++) {
            session.execute("SAVEPOINT writes");
            long start = System.nanoTime();
            session.execute("INSERT INTO " + target + " SELECT * FROM pg_temp.xray_probe");
            double elapsed = (System.nanoTime() - start) / 1e6;
            session.execute("ROLLBACK TO SAVEPOINT writes");
            if (run > 0) {
                times.add(elapsed);
            }
        }
        return times;
    }
}
