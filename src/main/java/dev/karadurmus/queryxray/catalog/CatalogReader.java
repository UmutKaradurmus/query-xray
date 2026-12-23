package dev.karadurmus.queryxray.catalog;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.karadurmus.queryxray.lab.Session;

/** Reads tables, columns, statistics and indexes of the demo schema. */
public final class CatalogReader {

    public static final String SCHEMA = "bookshop";

    // n_distinct below zero is a fraction of the row count.
    private static final String COLUMNS = """
            SELECT c.relname, a.attname, format_type(a.atttypid, a.atttypmod), c.reltuples::bigint,
                   CASE WHEN s.n_distinct < 0 THEN -s.n_distinct * c.reltuples ELSE s.n_distinct END,
                   s.correlation
              FROM pg_class c
              JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = ?
              JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
              LEFT JOIN pg_stats s ON s.schemaname = n.nspname AND s.tablename = c.relname AND s.attname = a.attname
             WHERE c.relkind = 'r'
             ORDER BY c.relname, a.attnum
            """;

    private static final String INDEXES = """
            SELECT t.relname, i.relname, am.amname, x.indpred IS NOT NULL, pg_get_indexdef(x.indexrelid, k.n, true)
              FROM pg_index x
              JOIN pg_class t ON t.oid = x.indrelid
              JOIN pg_namespace n ON n.oid = t.relnamespace AND n.nspname = ?
              JOIN pg_class i ON i.oid = x.indexrelid
              JOIN pg_am am ON am.oid = i.relam
             CROSS JOIN LATERAL generate_series(1, x.indnkeyatts) AS k(n)
             ORDER BY t.relname, i.relname, k.n
            """;

    private CatalogReader() {
    }

    public static Catalog read(Session session) {
        Map<String, List<Index>> indexes = new HashMap<>();
        Map<String, List<String>> keys = new LinkedHashMap<>();
        for (List<String> row : session.rows(INDEXES, SCHEMA)) {
            List<String> parts = keys.get(row.get(1));
            if (parts == null) {
                parts = new ArrayList<>();
                keys.put(row.get(1), parts);
                indexes.computeIfAbsent(row.get(0), t -> new ArrayList<>())
                        .add(new Index(row.get(1), row.get(2), parts, "t".equals(row.get(3))));
            }
            parts.add(row.get(4));
        }

        Map<String, Table> tables = new LinkedHashMap<>();
        for (List<String> row : session.rows(COLUMNS, SCHEMA)) {
            Table table = tables.computeIfAbsent(row.get(0), name -> new Table(SCHEMA, name,
                    Long.parseLong(row.get(3)), new LinkedHashMap<>(), indexes.getOrDefault(name, List.of())));
            table.columns().put(row.get(1), new Column(row.get(1), row.get(2), number(row.get(4)), number(row.get(5))));
        }
        return new Catalog(tables);
    }

    private static double number(String value) {
        return value == null ? 0 : Double.parseDouble(value);
    }
}
