package dev.interview.jvm.m09.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.assertj.core.groups.Tuple.tuple;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Ex09.1 criteria on fixed input. The G1 lines are copied from lab runs on JDK 25.0.5.1 (2026-12-08 and
// 2026-12-10; M09 §5 and §8 print the same shapes); the lines of criteria (2) and (3) are built so that every
// expected number can be computed by hand.
class GcLogSummaryTest {

    private static final List<String> G1_CYCLE = List.of(
            "[0.005s][info][gc] Using G1",
            "[0.159s][info][gc] GC(7) Pause Young (Concurrent Start) (G1 Evacuation Pause) 107M->79M(128M) 2.258ms",
            "[0.159s][info][gc] GC(8) Concurrent Mark Cycle",
            "[0.166s][info][gc] GC(9) Pause Young (Normal) (G1 Evacuation Pause) 110M->86M(128M) 1.641ms",
            "[0.170s][info][gc] GC(8) Pause Remark 105M->81M(128M) 0.555ms",
            "[0.173s][info][gc] GC(10) Pause Young (Normal) (G1 Evacuation Pause) 89M->68M(128M) 1.978ms",
            "[0.178s][info][gc] GC(8) Pause Cleanup 96M->96M(128M) 0.016ms",
            "[0.183s][info][gc] GC(11) Pause Young (Prepare Mixed) (G1 Evacuation Pause) 107M->77M(128M) 1.747ms",
            "[0.183s][info][gc] GC(8) Concurrent Mark Cycle 23.340ms",
            "[0.189s][info][gc] GC(12) Pause Young (Mixed) (G1 Evacuation Pause) 110M->74M(128M) 2.833ms");

    private static final List<String> TROUBLE = List.of(
            "[gc,heap] GC(0) Humongous regions: 27->1",
            "[0.036s][info][gc     ] GC(0) Pause Young (Concurrent Start) (G1 Humongous Allocation) 50M->4M(64M) 8.142ms",
            "[0.036s][info][gc     ] GC(1) Concurrent Undo Cycle",
            "[0.163s][info][gc     ] GC(2) Pause Young (Normal) (G1 Humongous Allocation) (Evacuation Failure: Allocation)"
                    + " 63M->63M(64M) 4.080ms",
            "[0.174s][info][gc     ] GC(3) Pause Full (G1 Compaction Pause) 63M->3M(64M) 12.413ms");

    private static GcLogSummary parse(List<String> lines) {
        return GcLogSummary.parse(lines.stream());
    }

    private static String youngPause(int gcId, String uptime, String heap, String millis) {
        return "[%ss][info][gc] GC(%d) Pause Young (Normal) (G1 Evacuation Pause) %s %sms"
                .formatted(uptime, gcId, heap, millis);
    }

    @Test
    @DisplayName("Ex09.1 · (1) the collector and every G1 pause kind, with id, cause, heap sizes and duration")
    void readsCollectorAndEveryPauseKind() {
        var summary = parse(G1_CYCLE);

        assertThat(summary.collector()).contains("G1");
        assertThat(summary.pauses())
                .extracting(Pause::kind)
                .containsExactly(
                        PauseKind.YOUNG_CONCURRENT_START,
                        PauseKind.YOUNG_NORMAL,
                        PauseKind.REMARK,
                        PauseKind.YOUNG_NORMAL,
                        PauseKind.CLEANUP,
                        PauseKind.YOUNG_PREPARE_MIXED,
                        PauseKind.YOUNG_MIXED);
        assertThat(summary.pauses().getFirst())
                .isEqualTo(new Pause(
                        7,
                        PauseKind.YOUNG_CONCURRENT_START,
                        "G1 Evacuation Pause",
                        Optional.empty(),
                        0.159,
                        107,
                        79,
                        128,
                        2.258));
        assertThat(summary.concurrentLines()).isEqualTo(2);
        assertThat(summary.unrecognizedLines()).isZero();
    }

    @Test
    @DisplayName("Ex09.1 · (1) Remark has no cause, a System.gc() cause keeps its parentheses, Full is read")
    void readsCauseShapes() {
        var summary = parse(List.of(
                "[0.170s][info][gc] GC(8) Pause Remark 105M->81M(128M) 0.555ms",
                "[0.648s][info][gc] GC(2) Pause Full (System.gc()) 28M->23M(64M) 14.880ms",
                "[2026-12-08T23:06:24.611+0000][0.063s][info][gc] GC(1) Pause Young (Normal) (G1 Evacuation Pause)"
                        + " 57M->17M(128M) 4.833ms"));

        assertThat(summary.pauses())
                .extracting(Pause::gcId, Pause::kind, Pause::cause, Pause::uptimeSeconds)
                .containsExactly(
                        tuple(8, PauseKind.REMARK, "", 0.170),
                        tuple(2, PauseKind.FULL, "System.gc()", 0.648),
                        tuple(1, PauseKind.YOUNG_NORMAL, "G1 Evacuation Pause", 0.063));
    }

    @Test
    @DisplayName("Ex09.1 · (1) lines it cannot read are counted, never fatal")
    void unreadableLinesAreCounted() {
        List<String> lines = List.of(
                "",
                "entries=40000",
                "[0.050s][info][gc,start] GC(0) Pause Young (Normal) (G1 Evacuation Pause)",
                "[0.051s][info][gc,task ] GC(0) Using 3 workers of 4 for evacuation",
                "[0.060s][info][gc] GC(4) Pause Young (Normal) (G1 Evacuation Pause) 57M->17M(128",
                "[0.063s][info][gc] GC(5) Pause Young (Allocation Failure) 57M->17M(128M) 4.833ms",
                "GC(6) Pause Young (Normal) (G1 Evacuation Pause) 57M->17M(128M) 4.833ms");

        var summary = parse(lines);

        assertThat(summary.pauses()).isEmpty();
        assertThat(summary.collector()).isEmpty();
        assertThat(summary.unrecognizedLines()).isEqualTo(lines.size());
    }

    @Test
    @DisplayName("Ex09.1 · (2) count, total, maximum and nearest-rank p99 of the pause durations")
    void pauseStatistics() {
        List<Integer> millis =
                new ArrayList<>(IntStream.rangeClosed(1, 100).boxed().toList());
        Collections.shuffle(millis, new Random(9));
        List<String> lines = IntStream.range(0, millis.size())
                .mapToObj(i -> youngPause(i, String.valueOf(1 + i), "60M->10M(128M)", millis.get(i) + ".000"))
                .toList();

        var hundred = parse(lines);
        var ten = parse(lines.subList(0, 10));

        assertThat(hundred.pauseCount()).isEqualTo(100);
        assertThat(hundred.totalPauseMillis()).isCloseTo(5050, within(1e-9));
        assertThat(hundred.maxPauseMillis()).isEqualTo(100);
        assertThat(hundred.p99PauseMillis()).isEqualTo(99);
        assertThat(ten.p99PauseMillis()).isEqualTo(ten.maxPauseMillis());
        assertThat(parse(List.of()).p99PauseMillis()).isZero();
    }

    @Test
    @DisplayName("Ex09.1 · (3) allocation rate between consecutive pauses and the share of time spent paused")
    void allocationRateAndOverhead() {
        // Pauses of 10 ms each. Running gaps 0.5 s, 0.25 s, 0.25 s; allocated 50, 25 and 25 MB: 100 MB/s.
        // The Remark in the middle frees 7 MB; a young-only calculation would miss that.
        var summary = parse(List.of(
                youngPause(0, "1.000", "60M->10M(128M)", "10.000"),
                youngPause(1, "1.510", "60M->12M(128M)", "10.000"),
                "[1.770s][info][gc] GC(2) Pause Remark 37M->30M(128M) 10.000ms",
                youngPause(3, "2.030", "55M->8M(128M)", "10.000"),
                "[4.000s][info][gc,heap,exit] Heap"));

        assertThat(summary.allocationRateMbPerSecond()).isCloseTo(100, within(1e-6));
        assertThat(summary.elapsedSeconds()).isEqualTo(4.0);
        assertThat(summary.gcOverhead()).isCloseTo(0.01, within(1e-9));
    }

    @Test
    @DisplayName("Ex09.1 · (5) humongous-caused pauses, evacuation failures and full collections are findings")
    void findingsFromFixture() {
        var summary = parse(TROUBLE);

        assertThat(summary.findings())
                .containsExactly(
                        new Finding(FindingRule.HUMONGOUS_ALLOCATION, 0, "G1 Humongous Allocation"),
                        new Finding(FindingRule.HUMONGOUS_ALLOCATION, 2, "G1 Humongous Allocation"),
                        new Finding(FindingRule.EVACUATION_FAILURE, 2, "Allocation"),
                        new Finding(FindingRule.FULL_COLLECTION, 3, "G1 Compaction Pause"));
        assertThat(parse(G1_CYCLE).findings()).isEmpty();
    }

    @Test
    @DisplayName("Ex09.1 · (5) an evacuation failure keeps the reason G1 printed, pinned regions included")
    void evacuationFailureReason() {
        var summary = parse(List.of("[0.200s][info][gc] GC(4) Pause Young (Normal) (G1 Evacuation Pause)"
                + " (Evacuation Failure: Allocation / Pinned) 120M->118M(128M) 3.100ms"));

        assertThat(summary.pauses().getFirst().cause()).isEqualTo("G1 Evacuation Pause");
        assertThat(summary.findings())
                .containsExactly(new Finding(FindingRule.EVACUATION_FAILURE, 4, "Allocation / Pinned"));
    }
}
