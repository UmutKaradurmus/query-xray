package dev.karadurmus.queryxray.lab;

import java.util.List;

/** A repeated measurement that is too noisy to be one number: the median and the range it was seen in. */
public record Spread(double medianMs, double minMs, double maxMs) {

    static Spread of(List<Double> runs) {
        List<Double> sorted = runs.stream().sorted().toList();
        return new Spread(Timing.median(sorted), sorted.getFirst(), sorted.getLast());
    }
}
