package dev.karadurmus.queryxray.lab;

import java.util.List;

/** Execution times of repeated warm-cache runs. */
public record Timing(double medianMs, double minMs, double maxMs, List<Double> runsMs, double planningMs) {

    static Timing of(List<Double> runs, double planningMs) {
        List<Double> sorted = runs.stream().sorted().toList();
        return new Timing(median(sorted), sorted.getFirst(), sorted.getLast(), List.copyOf(runs), planningMs);
    }

    static double median(List<Double> values) {
        List<Double> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }
}
