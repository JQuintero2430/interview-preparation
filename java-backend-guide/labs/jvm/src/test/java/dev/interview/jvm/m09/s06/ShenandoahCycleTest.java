package dev.interview.jvm.m09.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Shenandoah as -Xlog:gc prints it, for LiveSetChurn (40 MB live, allocated as fast as one thread can).
class ShenandoahCycleTest {

    // 2,000 MB in a 1 GB heap; in 128 MB, 400 MB already gives 3 to 6 degenerated cycles (10 of 10 runs, 2026-12-10),
    // and a longer run can thrash in degenerated and full cycles past ChildJvm's 60 s limit on a loaded machine.
    private static final String TOTAL_MB_ROOMY = "2000";
    private static final String TOTAL_MB_TIGHT = "400";

    private static List<String> churn(String heap, String totalMb, String... extra) throws Exception {
        var options = new ArrayList<>(List.of("-XX:+UseShenandoahGC", "-Xmx" + heap, "-Xlog:gc"));
        options.addAll(List.of(extra));
        var result = ChildJvm.run(LiveSetChurn.class.getName(), options, List.of("40", totalMb));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }

    @Test
    @DisplayName("M09 §6 · a Shenandoah cycle pauses to start and finish marking; marking itself is concurrent")
    void markingPausesAroundConcurrentMarking() throws Exception {
        var log = churn("1g", TOTAL_MB_ROOMY);

        assertThat(log).anyMatch(line -> line.contains("Pause Init Mark"));
        assertThat(log).anyMatch(line -> line.contains("Concurrent marking"));
        assertThat(log).anyMatch(line -> line.contains("Pause Final Mark"));
        assertThat(log).noneMatch(line -> line.contains("(Young)"));
    }

    @Test
    @DisplayName(
            "M09 §6 · Shenandoah runs in its generational mode with -XX:ShenandoahGCMode=generational, no unlock flag")
    void generationalMode_isAProductOption() throws Exception {
        var log = churn("1g", TOTAL_MB_ROOMY, "-XX:ShenandoahGCMode=generational");

        assertThat(log).noneMatch(line -> line.contains("UnlockExperimentalVMOptions"));
        assertThat(log).anyMatch(line -> line.contains("Pause Init Mark (Young)"));
        assertThat(log).anyMatch(line -> line.contains("Concurrent remembered set scanning"));
    }

    @Test
    @DisplayName("M09 §6 · without heap headroom Shenandoah falls back to stop-the-world degenerated cycles")
    void degeneratedCycles_withoutHeadroom() throws Exception {
        var log = churn("128m", TOTAL_MB_TIGHT);

        assertThat(log).anyMatch(line -> line.contains("Trigger: Handle Allocation Failure"));
        assertThat(log).anyMatch(line -> line.contains("Pause Degenerated GC ("));
    }
}
