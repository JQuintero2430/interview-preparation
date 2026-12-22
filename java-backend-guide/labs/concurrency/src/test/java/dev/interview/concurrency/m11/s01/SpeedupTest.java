package dev.interview.concurrency.m11.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SpeedupTest {

    @Test
    @DisplayName("M11 §1 · Amdahl: with p = 0.95 the speed-up never exceeds 20")
    void amdahlCeiling() {
        assertThat(Speedup.amdahlCeiling(0.95)).isCloseTo(20.0, within(1e-9));
        for (int n = 1; n <= 1_000_000; n *= 2) {
            assertThat(Speedup.amdahl(0.95, n)).isLessThan(20.0);
        }
        assertThat(Speedup.amdahl(0.95, 1_000_000)).isGreaterThan(19.99);
    }

    @Test
    @DisplayName("M11 §1 · Amdahl: 32 threads with p = 0.9 give less than 8x")
    void amdahlThirtyTwoThreads() {
        assertThat(Speedup.amdahl(0.9, 32)).isCloseTo(7.80, within(0.01));
        assertThat(Speedup.amdahl(0.9, 8)).isCloseTo(4.71, within(0.01));
        assertThat(Speedup.amdahlCeiling(0.9)).isCloseTo(10.0, within(1e-9));
    }

    @Test
    @DisplayName("M11 §1 · Amdahl: one processor, or no parallel part, gives no speed-up")
    void amdahlNoGain() {
        assertThat(Speedup.amdahl(0.9, 1)).isCloseTo(1.0, within(1e-12));
        assertThat(Speedup.amdahl(0.0, 64)).isCloseTo(1.0, within(1e-12));
        assertThat(Speedup.amdahl(1.0, 64)).isCloseTo(64.0, within(1e-9));
    }

    @ParameterizedTest(name = "p = {0}: n = 8 → {1}, n = 32 → {2}, ceiling {3}")
    @CsvSource({"0.5, 1.78, 1.94, 2", "0.9, 4.71, 7.80, 10", "0.95, 5.93, 12.55, 20", "0.99, 7.48, 24.43, 100"})
    @DisplayName("M11 §1 · the Amdahl table in the module")
    void amdahlTable(double p, double eight, double thirtyTwo, double ceiling) {
        assertThat(Speedup.amdahl(p, 8)).isCloseTo(eight, within(0.005));
        assertThat(Speedup.amdahl(p, 32)).isCloseTo(thirtyTwo, within(0.005));
        assertThat(Speedup.amdahlCeiling(p)).isCloseTo(ceiling, within(1e-6));
    }

    @Test
    @DisplayName("M11 §1 · Gustafson: the scaled speed-up grows linearly with n")
    void gustafsonLinear() {
        assertThat(Speedup.gustafson(0.9, 32)).isCloseTo(28.9, within(1e-9));
        double step = Speedup.gustafson(0.9, 33) - Speedup.gustafson(0.9, 32);
        assertThat(step).isCloseTo(0.9, within(1e-9));
        assertThat(Speedup.gustafson(0.9, 1)).isCloseTo(1.0, within(1e-12));
    }

    @Test
    @DisplayName("M11 §1 · Gustafson's 1988 case: serial parts of 0.4 % to 0.8 % on 1,024 processors give about 201"
            + " to 112 as a fixed-size speed-up and about 1,020 to 1,016 as a scaled one")
    void gustafsonSandiaCase() {
        assertThat(Speedup.amdahl(1 - 0.004, 1024)).isCloseTo(201.1, within(0.1));
        assertThat(Speedup.amdahl(1 - 0.008, 1024)).isCloseTo(111.5, within(0.1));
        assertThat(Speedup.gustafson(1 - 0.004, 1024)).isCloseTo(1019.9, within(0.1));
        assertThat(Speedup.gustafson(1 - 0.008, 1024)).isCloseTo(1015.8, within(0.1));
        // The paper's form N + (1 - N) * s' is the same line as (1 - p) + p * n with s' = 1 - p.
        double serial = 0.006;
        assertThat(Speedup.gustafson(1 - serial, 1024)).isCloseTo(1024 + (1 - 1024) * serial, within(1e-9));
    }

    @Test
    @DisplayName("M11 §1 · the formulas reject a fraction outside [0, 1] and fewer than one processor")
    void rejectsInvalidInput() {
        assertThatIllegalArgumentException().isThrownBy(() -> Speedup.amdahl(1.5, 4));
        assertThatIllegalArgumentException().isThrownBy(() -> Speedup.gustafson(0.5, 0));
    }
}
