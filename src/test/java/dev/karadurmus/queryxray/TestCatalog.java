package dev.karadurmus.queryxray;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.catalog.Column;
import dev.karadurmus.queryxray.catalog.Index;
import dev.karadurmus.queryxray.catalog.Table;

/** The parts of the demo schema the unit tests need, with the statistics of the full data set. */
public final class TestCatalog {

    private TestCatalog() {
    }

    public static Catalog bookshop() {
        Map<String, Table> tables = new LinkedHashMap<>();
        add(tables, "orders", 1_200_000, List.of(btree("orders_pkey", "id"), btree("orders_created_at_idx",
                "created_at")), col("id", "bigint", 1_200_000, 1), col("customer_id", "bigint", 280_000, 0),
                col("status", "text", 4, 0.8), col("total", "numeric(10,2)", 30_000, 0),
                col("created_at", "timestamp with time zone", 1_200_000, 1));
        add(tables, "customer", 300_000, List.of(btree("customer_pkey", "id"), btree("customer_email_idx", "email")),
                col("id", "bigint", 300_000, 1), col("email", "text", 300_000, 0), col("full_name", "text", 320, 0),
                col("city", "text", 40, 0), col("country", "text", 8, 0));
        add(tables, "book", 200_000, List.of(btree("book_pkey", "id")), col("id", "bigint", 200_000, 1),
                col("title", "text", 200_000, 0), col("author_id", "bigint", 40_000, 0));
        add(tables, "review", 500_000, List.of(btree("review_pkey", "id")), col("id", "bigint", 500_000, 1),
                col("book_id", "bigint", 90_000, 0), col("rating", "smallint", 5, 0.2),
                col("created_at", "timestamp with time zone", 500_000, 1));
        add(tables, "city", 40, List.of(), col("name", "text", 40, 0));
        return new Catalog(tables);
    }

    private static Index btree(String name, String key) {
        return new Index(name, "btree", List.of(key), false);
    }

    private static Column col(String name, String type, double distinct, double correlation) {
        return new Column(name, type, distinct, correlation);
    }

    private static void add(Map<String, Table> tables, String name, long rows, List<Index> indexes,
            Column... columns) {
        Map<String, Column> byName = new LinkedHashMap<>();
        for (Column column : columns) {
            byName.put(column.name(), column);
        }
        tables.put(name, new Table("bookshop", name, rows, byName, indexes));
    }
}
