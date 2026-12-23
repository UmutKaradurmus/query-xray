package dev.karadurmus.queryxray.lab;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.springframework.stereotype.Component;

import dev.karadurmus.queryxray.advisor.IndexCandidate;
import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.catalog.Table;
import dev.karadurmus.queryxray.condition.Identifiers;
import dev.karadurmus.queryxray.config.XrayProperties;
import dev.karadurmus.queryxray.plan.Operation;

/**
 * Builds indexes for real, runs the query again and throws them away: everything happens in one transaction
 * that is rolled back, so the demo database ends as it began.
 */
@Component
class Prover {

    /**
     * @param used        whether the real plan actually uses every one of the new indexes
     * @param insert      time to insert {@code probeRows} rows with the indexes in place
     * @param baseInsert  the same without them, measured right after
     */
    record Proof(Measurement measurement, List<String> indexNames, boolean used, long sizeBytes, double buildMs,
            Spread insert, Spread baseInsert) {
    }

    private final Database database;
    private final XrayProperties properties;

    Prover(Database database, XrayProperties properties) {
        this.database = database;
        this.properties = properties;
    }

    Proof prove(String sql, List<IndexCandidate> indexes, Catalog catalog) {
        try (Session session = database.owner()) {
            session.execute("SET LOCAL statement_timeout = " + properties.buildTimeout().toMillis());
            session.execute("SET LOCAL lock_timeout = '5s'");

            List<String> names = new ArrayList<>();
            long size = 0;
            double buildMs = 0;
            for (IndexCandidate index : indexes) {
                String name = "xray_candidate_" + names.size();
                long start = System.nanoTime();
                session.createIndex(index.ddl(name));
                buildMs += (System.nanoTime() - start) / 1e6;
                size += Long.parseLong(session.rows("SELECT pg_relation_size(?::regclass)",
                        index.schema() + "." + name).getFirst().getFirst());
                if (index.hasExpression()) {
                    // Without statistics the planner would guess the selectivity of the expression.
                    session.execute("ANALYZE " + Identifiers.quote(index.schema()) + "."
                            + Identifiers.quote(index.table()));
                }
                names.add(name);
            }

            session.execute("SAVEPOINT measure");
            session.execute("SET LOCAL ROLE xray_reader");
            session.execute("SET LOCAL statement_timeout = " + properties.queryTimeout().toMillis());
            session.execute("SET TRANSACTION READ ONLY");
            Measurement measurement = Measurement.take(session, sql, properties.timedRuns());
            session.execute("ROLLBACK TO SAVEPOINT measure");

            boolean used = names.stream().allMatch(name -> measurement.plan().root().stream()
                    .anyMatch(n -> n.operation() instanceof Operation.Scan s && name.equals(s.index())));

            List<String> tables = indexes.stream().map(IndexCandidate::table).distinct().toList();
            // Same transaction, same moment, same cache: with the new indexes, then with them dropped again.
            Spread insert = insertTime(session, catalog, tables);
            for (int i = 0; i < names.size(); i++) {
                session.execute("DROP INDEX " + Identifiers.quote(indexes.get(i).schema()) + "." + names.get(i));
            }
            Spread baseInsert = insertTime(session, catalog, tables);
            session.rollback();
            tables.forEach(name -> vacuum(session, table(catalog, name)));
            return new Proof(measurement, List.copyOf(names), used, size, buildMs, insert, baseInsert);
        }
    }

    /** Each run is the inserts into every indexed table added up. */
    private Spread insertTime(Session session, Catalog catalog, List<String> tables) {
        List<List<Double>> perTable = tables.stream()
                .map(name -> WriteProbe.insertMs(session, table(catalog, name), properties.probeRows()))
                .toList();
        return Spread.of(IntStream.range(0, perTable.getFirst().size())
                .mapToObj(run -> perTable.stream().mapToDouble(times -> times.get(run)).sum())
                .toList());
    }

    private static Table table(Catalog catalog, String name) {
        return catalog.table(name).orElseThrow();
    }

    /** Removes the dead rows the insert probes leave behind, so they do not slow down later measurements. */
    private static void vacuum(Session session, Table table) {
        session.executeOutsideTransaction("VACUUM " + Identifiers.quote(table.schema()) + "."
                + Identifiers.quote(table.name()));
    }
}
