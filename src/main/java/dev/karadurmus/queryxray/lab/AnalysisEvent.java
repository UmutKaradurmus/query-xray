package dev.karadurmus.queryxray.lab;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import dev.karadurmus.queryxray.advisor.IndexSearch;
import dev.karadurmus.queryxray.findings.Finding;

/** What an analysis reports, in order, while it works. */
public sealed interface AnalysisEvent {

    /** The name of the server-sent event. */
    String name();

    /** Work is starting; {@code total} is the number of index options being proven, when in that phase. */
    record Stage(Phase phase, int current, int total) implements AnalysisEvent {

        public enum Phase {
            MEASURING, SEARCHING, PROVING
        }

        @Override
        public String name() {
            return "stage";
        }
    }

    record Baseline(PlanReport plan, List<Finding> findings) implements AnalysisEvent {

        @Override
        public String name() {
            return "baseline";
        }
    }

    record Search(double baseCost, List<Candidate> candidates) implements AnalysisEvent {

        /** A candidate the planner was asked about; {@code cost} is null if PostgreSQL rejected it. */
        public record Candidate(String ddl, Double cost, boolean used, long estimatedBytes, List<String> reasons,
                String error) {
        }

        static Search of(IndexSearch.Result result) {
            return new Search(result.baseCost(), result.tried().stream()
                    .map(t -> new Candidate(t.index().ddl(), t.cost(), t.used(), t.sizeBytes(),
                            t.index().reasons().stream().map(Enum::name).toList(), t.error()))
                    .toList());
        }

        @Override
        public String name() {
            return "search";
        }
    }

    /** One index option, built and measured. */
    record Proof(List<String> ddl, double plannerCost, boolean used, long sizeBytes, double buildMs, Spread insert,
            Spread baseInsert, Verdict verdict, PlanReport plan) implements AnalysisEvent {

        @Override
        public String name() {
            return "proof";
        }
    }

    record Done(Instant measuredAt, Map<String, String> server, int probeRows) implements AnalysisEvent {

        @Override
        public String name() {
            return "done";
        }
    }
}
