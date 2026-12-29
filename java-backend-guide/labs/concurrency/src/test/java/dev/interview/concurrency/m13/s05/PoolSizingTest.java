package dev.interview.concurrency.m13.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PoolSizingTest {

    @Test
    @DisplayName("M13 §5 · PoolSizing.forCpuBound returns the available processors")
    void cpuBoundIsTheProcessorCount() {
        assertThat(PoolSizing.forCpuBound()).isEqualTo(Runtime.getRuntime().availableProcessors());
    }

    @ParameterizedTest(name = "{0} cores, utilization {1}, wait {2} ms, compute {3} ms -> {4} threads")
    @CsvSource({
        "8, 1.0,  0, 10,   8", // pure CPU work: the formula gives the core count
        "8, 1.0, 90, 10,  80", // a remote call that waits 9 times as long as it computes
        "8, 0.5, 90, 10,  40", // the same work, leaving half the CPU for everything else
        "4, 0.75, 50, 5,  33", // 4 x 0.75 x (1 + 10)
        "2, 1.0, 90, 10,  20", // the same service on a 2-CPU container
        "16, 1.0, 190, 10, 320" // a slower downstream: 20 times the cores
    })
    @DisplayName("M13 §5 · forIoBound(cores, utilization, waitToCompute) matches the formula on worked numbers")
    void ioBoundMatchesTheFormula(int cores, double utilization, long waitMs, long computeMs, int expected) {
        int threads =
                PoolSizing.forIoBound(cores, utilization, Duration.ofMillis(waitMs), Duration.ofMillis(computeMs));

        assertThat(threads).isEqualTo(expected);
    }

    @Test
    @DisplayName(
            "M13 §5 · Little's Law gives the same size: throughput the cores allow x time each task holds a thread")
    void littlesLawAgreesWithTheFormula() {
        int cores = 8;
        double utilization = 1.0;
        Duration compute = Duration.ofMillis(10);
        Duration waiting = Duration.ofMillis(90);
        // 8 cores, each busy 10 ms per task, complete at most 8 x 1.0 / 0.010 s = 800 tasks per second.
        double throughput = cores * utilization / (compute.toNanos() / 1e9);

        int fromLittle = PoolSizing.fromLittlesLaw(throughput, compute.plus(waiting));

        assertThat(fromLittle).isEqualTo(80);
        assertThat(fromLittle).isEqualTo(PoolSizing.forIoBound(cores, utilization, waiting, compute));
    }

    @Test
    @DisplayName("M13 §5 · Little's Law on a request rate: 400 per second at 100 ms each keep 40 in flight")
    void littlesLawOnARequestRate() {
        assertThat(PoolSizing.fromLittlesLaw(400, Duration.ofMillis(100))).isEqualTo(40);
        assertThat(PoolSizing.fromLittlesLaw(0.5, Duration.ofMillis(100))).isEqualTo(1);
    }

    @Test
    @DisplayName("M13 §5 · the downstream limit caps the computed size")
    void downstreamLimitCaps() {
        assertThat(PoolSizing.capToDownstream(80, 20)).isEqualTo(20);
        assertThat(PoolSizing.capToDownstream(8, 20)).isEqualTo(8);
    }

    @Test
    @DisplayName("M13 §5 · inputs outside the formula's domain are refused")
    void invalidInputs() {
        Duration ten = Duration.ofMillis(10);
        assertThatThrownBy(() -> PoolSizing.forIoBound(0, 1.0, ten, ten)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PoolSizing.forIoBound(8, 1.5, ten, ten)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PoolSizing.forIoBound(8, 1.0, ten, Duration.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PoolSizing.fromLittlesLaw(0, ten)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PoolSizing.capToDownstream(8, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
