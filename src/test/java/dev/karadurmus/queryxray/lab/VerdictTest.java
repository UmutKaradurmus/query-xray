package dev.karadurmus.queryxray.lab;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class VerdictTest {

    private static Timing runs(Double... ms) {
        return Timing.of(List.of(ms), 0);
    }

    @Test
    void reportsMedianAndSpread() {
        Timing timing = runs(12.0, 10.0, 40.0, 11.0, 13.0);

        assertThat(timing.medianMs()).isEqualTo(12);
        assertThat(timing.minMs()).isEqualTo(10);
        assertThat(timing.maxMs()).isEqualTo(40);
        assertThat(runs(1.0, 3.0).medianMs()).isEqualTo(2);
    }

    @Test
    void overlappingSpreadsAreNoDifferenceWhateverTheMedians() {
        assertThat(Verdict.of(runs(10.0, 30.0, 50.0), runs(9.0, 11.0, 12.0))).isEqualTo(Verdict.NO_DIFFERENCE);
        assertThat(Verdict.of(runs(30.0, 31.0, 32.0), runs(1.0, 1.0, 2.0))).isEqualTo(Verdict.FASTER);
        assertThat(Verdict.of(runs(30.0, 31.0, 32.0), runs(28.0, 29.0, 29.5))).isEqualTo(Verdict.SLIGHTLY_FASTER);
        assertThat(Verdict.of(runs(10.0, 11.0, 12.0), runs(15.0, 16.0, 17.0))).isEqualTo(Verdict.SLOWER);
    }
}
