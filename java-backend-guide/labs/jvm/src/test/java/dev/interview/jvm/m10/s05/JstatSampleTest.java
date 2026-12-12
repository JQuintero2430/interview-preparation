package dev.interview.jvm.m10.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JstatSampleTest {

    // Lines as jstat -gcutil <pid> 200 2 printed them on JDK 25.0.5.1 under G1 (lab probe, 2026-12-12).
    private static final List<String> OUTPUT = List.of(
            "  S0     S1     E      O      M     CCS    YGC     YGCT     FGC    FGCT     CGC    CGCT       GCT   ",
            "     -      -   0.00  36.10  44.88   6.30      0     0.000     1     0.009     0     0.000     0.009",
            "     -      -  12.50  36.10  44.88   6.30      1     0.004     1     0.009     0     0.000     0.013");

    @Test
    @DisplayName("M10 §5 · each jstat line after the header is one sample keyed by column")
    void parsesOneSamplePerLine() {
        var samples = JstatSample.parse(OUTPUT);

        assertThat(samples).hasSize(2);
        assertThat(samples.getFirst().columns())
                .containsExactly("S0", "S1", "E", "O", "M", "CCS", "YGC", "YGCT", "FGC", "FGCT", "CGC", "CGCT", "GCT");
        assertThat(samples.get(1).value("YGC")).isEqualTo("1");
    }

    @Test
    @DisplayName("M10 §5 · a dash means the space does not exist under this collector")
    void readsUtilizationAndDashes() {
        var sample = JstatSample.parse(OUTPUT).get(1);

        assertThat(sample.utilization("E")).hasValue(12.5);
        assertThat(sample.utilization("S0")).isEmpty();
    }

    @Test
    @DisplayName("M10 §5 · output with no header yields no samples")
    void emptyOutputHasNoSamples() {
        assertThat(JstatSample.parse(List.of())).isEmpty();
    }
}
