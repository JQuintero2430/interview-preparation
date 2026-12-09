package dev.interview.jvm.m09.s09;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// What -Xlog:safepoint writes in JDK 25: one line per safepoint, named after the VM operation, with the time to reach
// the safepoint, the time at it, and the total.
class SafepointLogTest {

    private static final String OBSERVED = "[0.288s][info][safepoint] Safepoint \"G1CollectFull\", Time since last:"
            + " 272215995 ns, Reaching safepoint: 99967 ns, At safepoint: 4493895 ns, Leaving safepoint: 57365 ns,"
            + " Total: 4651227 ns, Threads: 2 runnable, 11 total";

    @Test
    @DisplayName("M09 §9 · SafepointLogLine reads every field of a JDK 25 safepoint line and ignores other lines")
    void parse_readsEveryField() {
        var line = SafepointLogLine.parse(OBSERVED).orElseThrow();

        assertThat(line.operation()).isEqualTo("G1CollectFull");
        assertThat(line.reachingNanos()).isEqualTo(99_967);
        assertThat(line.atSafepointNanos()).isEqualTo(4_493_895);
        assertThat(line.totalNanos()).isEqualTo(4_651_227);
        assertThat(line.runnableThreads()).isEqualTo(2);
        assertThat(line.totalThreads()).isEqualTo(11);
        assertThat(line.reachingShare()).isLessThan(0.05);
        assertThat(SafepointLogLine.parse("[0.290s][info][gc] GC(0) Pause Full (System.gc()) 2M->1M(10M) 4.6ms"))
                .isEmpty();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
        "-XX:+UseSerialGC, SerialGCCollect",
        "-XX:+UseParallelGC, ParallelGCCollect",
        "-XX:+UseG1GC, G1CollectFull"
    })
    @DisplayName("M09 §9 · -Xlog:safepoint prints the operation and the reaching and at-safepoint times")
    void systemGc_logsOneSafepointNamedAfterTheOperation(String collector, String operation) throws Exception {
        var result = ChildJvm.run(
                TtspProbe.class.getName(), List.of(collector, "-Xmx64m", "-Xlog:safepoint"), List.of("idle"));

        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        var line = result.lines().stream()
                .map(SafepointLogLine::parse)
                .flatMap(Optional::stream)
                .filter(l -> l.operation().equals(operation))
                .findFirst()
                .orElseThrow();
        assertThat(line.totalNanos()).isEqualTo(line.reachingNanos() + line.atSafepointNanos() + line.leavingNanos());
        assertThat(line.runnableThreads()).isBetween(0, line.totalThreads());
    }

    @Test
    @DisplayName("M09 §9 · -Xlog:gc* does not select the safepoint lines; they need the safepoint tag")
    void gcStar_doesNotSelectSafepointLines() throws Exception {
        var gcOnly = ChildJvm.run(
                TtspProbe.class.getName(), List.of("-XX:+UseG1GC", "-Xmx64m", "-Xlog:gc*"), List.of("idle"));
        var both = ChildJvm.run(
                TtspProbe.class.getName(), List.of("-XX:+UseG1GC", "-Xmx64m", "-Xlog:gc*,safepoint"), List.of("idle"));

        assertThat(gcOnly.lines())
                .noneSatisfy(line -> assertThat(SafepointLogLine.parse(line)).isPresent());
        assertThat(both.lines())
                .anySatisfy(line -> assertThat(SafepointLogLine.parse(line)).isPresent());
    }

    @Test
    @DisplayName("M09 §9 · thread dumps and deadlock detection stop the world at a safepoint too")
    void threadDumpsAndDeadlockDetection_areSafepointOperations() throws Exception {
        var result =
                ChildJvm.run(VmOperationsProbe.class.getName(), List.of("-XX:+UseG1GC", "-Xlog:safepoint"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(operationAfter(result.lines(), "step: Thread.getAllStackTraces"))
                .isEqualTo("ThreadDump");
        assertThat(operationAfter(result.lines(), "step: ThreadMXBean.dumpAllThreads"))
                .isEqualTo("ThreadDump");
        assertThat(operationAfter(result.lines(), "step: ThreadMXBean.findDeadlockedThreads"))
                .isEqualTo("FindDeadlocks");
    }

    @Test
    @DisplayName("M09 §9 · PrintSafepointStatistics is unrecognized in JDK 25")
    void printSafepointStatistics_isUnrecognized() throws Exception {
        var result = ChildJvm.run(
                PrintedFlags.NoOpMain.class.getName(), List.of("-XX:+PrintSafepointStatistics"), List.of());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines()).contains("Unrecognized VM option 'PrintSafepointStatistics'");
    }

    private static String operationAfter(List<String> lines, String marker) {
        return lines.subList(lines.indexOf(marker), lines.size()).stream()
                .map(SafepointLogLine::parse)
                .flatMap(Optional::stream)
                .findFirst()
                .orElseThrow()
                .operation();
    }
}
