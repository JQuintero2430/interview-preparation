package dev.interview.jvm.m09.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.support.GcLogLines;
import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// Time-to-safepoint with a compiled counted loop running (TtspProbe "loop"). Timing is asserted with wide margins:
// a loop without polls holds the safepoint for hundreds of milliseconds (about 2 s observed on 2026-12-09), a loop
// with polls for well under a tenth of that.
class TimeToSafepointTest {

    private static final long MS = 1_000_000L;

    private static ChildJvm.Result runLoop(List<String> flags) throws Exception {
        var options = new ArrayList<>(List.of("-Xmx64m", "-Xlog:gc,safepoint"));
        options.addAll(flags);
        var result = ChildJvm.run(TtspProbe.class.getName(), options, List.of("loop"));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result;
    }

    private static SafepointLogLine gcSafepoint(ChildJvm.Result result, String operation) {
        return result.lines().stream()
                .map(SafepointLogLine::parse)
                .flatMap(Optional::stream)
                .filter(line -> line.operation().equals(operation))
                .findFirst()
                .orElseThrow();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "-XX:+UseSerialGC, false, 0, 0",
        "-XX:+UseParallelGC, false, 0, 0",
        "-XX:+UseG1GC, true, 1000, 100",
        "-XX:+UseZGC, true, 1000, 100",
        "-XX:+UseShenandoahGC, true, 1000, 100"
    })
    @DisplayName(
            "M09 §9 · G1, ZGC and Shenandoah keep safepoints in counted loops by default; Serial and Parallel do not")
    void countedLoopSafepoints_dependOnTheCollector(
            String collector, String keepsPolls, String stripMiningIter, String shortLoop) throws Exception {
        var printed = PrintedFlags.of(List.of(collector));

        assertThat(printed.get("UseCountedLoopSafepoints").value()).isEqualTo(keepsPolls);
        assertThat(printed.get("LoopStripMiningIter").value()).isEqualTo(stripMiningIter);
        assertThat(printed.get("LoopStripMiningIterShortLoop").value()).isEqualTo(shortLoop);
    }

    @Test
    @DisplayName("M09 §9 · UseCountedLoopSafepoints alone under Serial polls on every iteration, with a warning")
    void countedLoopSafepointsAlone_setsStripMiningToOne() throws Exception {
        var options = List.of("-XX:+UseSerialGC", "-XX:+UseCountedLoopSafepoints");
        var printed = PrintedFlags.of(options);
        var result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), options, List.of());

        assertThat(printed.get("LoopStripMiningIter").value()).isEqualTo("1");
        assertThat(result.lines())
                .contains("When counted loop safepoints are enabled, LoopStripMiningIter must be at least 1"
                        + " (a safepoint every 1 iteration): setting it to 1");
    }

    @Test
    @DisplayName("M09 §9 · a counted loop without polls delays a safepoint")
    void loopWithoutPolls_delaysTheSafepoint() throws Exception {
        var withoutPolls = gcSafepoint(runLoop(List.of("-XX:+UseSerialGC")), "SerialGCCollect");
        var withPolls = gcSafepoint(
                runLoop(List.of("-XX:+UseSerialGC", "-XX:+UseCountedLoopSafepoints", "-XX:LoopStripMiningIter=1000")),
                "SerialGCCollect");

        assertThat(withoutPolls.reachingNanos()).isGreaterThan(300 * MS);
        assertThat(withoutPolls.reachingShare()).isGreaterThan(0.9);
        assertThat(withPolls.reachingNanos() * 10).isLessThan(withoutPolls.reachingNanos());
    }

    @Test
    @DisplayName("M09 §9 · the GC log's pause time leaves out the time spent reaching the safepoint")
    void gcLogPause_excludesTimeToSafepoint() throws Exception {
        var result = runLoop(List.of("-XX:+UseG1GC", "-XX:-UseCountedLoopSafepoints"));
        var safepoint = gcSafepoint(result, "G1CollectFull");
        var pause = GcLogLines.pauses(result.lines()).getFirst();

        assertThat(pause.title()).isEqualTo("Pause Full (System.gc())");
        assertThat(safepoint.reachingNanos()).isGreaterThan(300 * MS);
        assertThat(pause.millis() * MS * 10).isLessThan(safepoint.totalNanos());
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).startsWith("System.gc() returned after ms: "))
                .noneSatisfy(line -> assertThat(line).isEqualTo("System.gc() returned after ms: 0"));
    }

    @Test
    @DisplayName("M09 §9 · SafepointTimeout names the thread that has not reached the safepoint")
    void safepointTimeout_namesTheLateThread() throws Exception {
        var result = runLoop(List.of("-XX:+UseSerialGC", "-XX:+SafepointTimeout", "-XX:SafepointTimeoutDelay=200"));

        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).endsWith("# SafepointSynchronize::begin: Timeout detected:"))
                .anySatisfy(line -> assertThat(line).contains("[warning][safepoint] # \"hot-loop\""));
    }
}
