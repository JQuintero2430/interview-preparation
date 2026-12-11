package dev.interview.jvm.m10.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The rounds differ because the first ones run in the interpreter and in C1 code while later ones run C2 code (§1),
// but how much they differ depends on the machine and the moment. The test asserts only that every round ran and
// printed a time; the spread is reported in the module as a dated observation (STYLE-GUIDE §7.5).
class NaiveTimingTest {

    @Test
    @DisplayName("M10 §4 · a naive timing loop reports wildly different times for the first and the last rounds")
    void everyRoundPrintsATime() throws Exception {
        ChildJvm.Result result = ChildJvm.run(NaiveTimingProbe.class.getName(), List.of(), List.of());

        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        List<Long> times = RoundTimes.parse(result.lines());
        assertThat(times)
                .hasSize(NaiveTimingProbe.ROUNDS)
                .allSatisfy(time -> assertThat(time).isPositive());
    }
}
