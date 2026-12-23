package dev.karadurmus.queryxray.lab;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import dev.karadurmus.queryxray.advisor.CandidateGenerator;
import dev.karadurmus.queryxray.advisor.IndexCandidate;
import dev.karadurmus.queryxray.advisor.IndexSearch;
import dev.karadurmus.queryxray.catalog.Catalog;
import dev.karadurmus.queryxray.catalog.CatalogReader;
import dev.karadurmus.queryxray.config.XrayProperties;
import dev.karadurmus.queryxray.findings.PlanView;
import dev.karadurmus.queryxray.findings.RuleEngine;
import dev.karadurmus.queryxray.lab.AnalysisEvent.Stage;
import dev.karadurmus.queryxray.plan.PlanParser;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/** Measure, explain, search, prove. One analysis at a time: two would disturb each other's measurements. */
@Service
public class Analyzer {

    private static final Logger log = LoggerFactory.getLogger(Analyzer.class);

    private final Database database;
    private final Prover prover;
    private final XrayProperties properties;
    private final Timer duration;
    private final Semaphore lab = new Semaphore(1);

    Analyzer(Database database, Prover prover, XrayProperties properties, MeterRegistry meters) {
        this.database = database;
        this.prover = prover;
        this.properties = properties;
        this.duration = meters.timer("xray.analysis");
    }

    /** A turn at the laboratory; closing it lets the next analysis in. */
    public final class Slot implements AutoCloseable {

        @Override
        public void close() {
            lab.release();
        }
    }

    public Slot reserve() {
        if (!lab.tryAcquire()) {
            throw new LabBusyException();
        }
        return new Slot();
    }

    /** Has the server parse and plan the statement without running it, so mistakes surface immediately. */
    public void check(String sql) {
        try (Session session = database.reader()) {
            PlanParser.parse(session.explain(sql, "VERBOSE"));
        }
    }

    public void analyze(String sql, Consumer<AnalysisEvent> events) {
        duration.record(() -> run(sql, events));
    }

    private void run(String sql, Consumer<AnalysisEvent> events) {
        long start = System.nanoTime();
        events.accept(new Stage(Stage.Phase.MEASURING, 0, 0));
        Catalog catalog;
        Measurement before;
        IndexSearch.Result search;
        Map<String, String> server = new LinkedHashMap<>();
        try (Session session = database.reader()) {
            catalog = CatalogReader.read(session);
            before = Measurement.take(session, sql, properties.timedRuns());
            PlanView view = new PlanView(before.plan(), catalog);
            events.accept(new AnalysisEvent.Baseline(PlanReport.of(before, view), RuleEngine.examine(view)));

            events.accept(new Stage(Stage.Phase.SEARCHING, 0, 0));
            List<IndexCandidate> candidates = new CandidateGenerator(catalog).candidates(before.plan().root());
            search = new IndexSearch().search(candidates, new HypoProbe(session, sql));
            events.accept(AnalysisEvent.Search.of(search));
            for (String setting : List.of("server_version", "shared_buffers", "work_mem", "jit",
                    "random_page_cost", "max_parallel_workers_per_gather")) {
                server.put(setting, session.rows("SELECT current_setting(?)", setting).getFirst().getFirst());
            }
        }
        prove(sql, catalog, before, search, events);
        events.accept(new AnalysisEvent.Done(Instant.now(), server, properties.probeRows()));
        log.atInfo().addKeyValue("options", search.options().size())
                .addKeyValue("baselineMs", before.timing().medianMs())
                .addKeyValue("tookMs", (System.nanoTime() - start) / 1_000_000)
                .log("Analysis finished");
    }

    private void prove(String sql, Catalog catalog, Measurement before, IndexSearch.Result search,
            Consumer<AnalysisEvent> events) {
        if (search.options().isEmpty()) {
            return;
        }
        int total = search.options().size();
        events.accept(new Stage(Stage.Phase.PROVING, 1, total));
        for (int i = 0; i < total; i++) {
            if (i > 0) {
                events.accept(new Stage(Stage.Phase.PROVING, i + 1, total));
            }
            IndexSearch.Option option = search.options().get(i);
            Prover.Proof proof = prover.prove(sql, option.indexes(), catalog);
            PlanReport report = PlanReport.of(proof.measurement(), new PlanView(proof.measurement().plan(), catalog));
            events.accept(new AnalysisEvent.Proof(option.indexes().stream().map(IndexCandidate::ddl).toList(),
                    option.cost(), proof.used(), proof.sizeBytes(), proof.buildMs(), proof.insert(),
                    proof.baseInsert(), Verdict.of(before.timing(), proof.measurement().timing()),
                    rename(report, proof.indexNames(), option.indexes())));
        }
    }

    /** The throwaway names mean nothing to a reader; show what the index is on instead. */
    private static PlanReport rename(PlanReport report, List<String> names, List<IndexCandidate> indexes) {
        Map<String, String> labels = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            labels.put(names.get(i), "new: " + indexes.get(i).table() + " ("
                    + String.join(", ", indexes.get(i).keys().stream().map(IndexCandidate.Key::column).toList())
                    + ")");
        }
        return new PlanReport(rename(report.root(), labels), report.timing(), report.planMs(), report.executionMs(),
                report.settings());
    }

    private static PlanReport.Node rename(PlanReport.Node n, Map<String, String> labels) {
        return new PlanReport.Node(n.id(), n.type(), n.relation(), n.alias(),
                n.index() == null ? null : labels.getOrDefault(n.index(), n.index()), n.subplan(), n.details(),
                n.estimate(), n.actual(), n.errorFactor(), n.underestimated(), n.stoppedEarly(), n.neverExecuted(),
                n.rows(), n.loops(), n.processes(), n.selfMs(), n.totalMs(), n.rowsRemoved(), n.buffers(),
                n.children().stream().map(c -> rename(c, labels)).toList());
    }
}
