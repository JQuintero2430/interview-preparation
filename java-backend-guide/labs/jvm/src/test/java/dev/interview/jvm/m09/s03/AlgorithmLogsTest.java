package dev.interview.jvm.m09.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// One run of the same workload per collector, with -Xlog:gc,gc+phases: each collector's log names the algorithm.
class AlgorithmLogsTest {

    static Stream<Arguments> collectors() {
        return Stream.of(
                Arguments.of(
                        "Serial: copying young pauses, a four-phase mark-compact full collection",
                        List.of("-XX:+UseSerialGC", "-Xmx64m"),
                        List.of(
                                "Pause Young (Allocation Failure)",
                                "Phase 1: Mark live objects",
                                "Phase 2: Compute new object addresses",
                                "Phase 3: Adjust pointers",
                                "Phase 4: Move objects")),
                Arguments.of(
                        "Parallel: parallel mark-compact full collection",
                        List.of("-XX:+UseParallelGC", "-Xmx64m"),
                        List.of(
                                "Pause Young (Allocation Failure)",
                                "Marking Phase",
                                "Summary Phase",
                                "Adjust Pointers",
                                "Compaction Phase")),
                Arguments.of(
                        "G1: evacuation pauses, a mark-compact full collection as the fallback",
                        List.of("-XX:+UseG1GC", "-Xmx64m"),
                        List.of(
                                "Pause Young (Normal) (G1 Evacuation Pause)",
                                "Evacuate Collection Set",
                                "Pause Full (System.gc())",
                                "Phase 1: Mark live objects",
                                "Phase 4: Compact heap")),
                Arguments.of(
                        "G1: concurrent marking between a start pause, Remark and Cleanup",
                        List.of("-XX:+UseG1GC", "-Xmx64m", "-XX:+ExplicitGCInvokesConcurrent"),
                        List.of(
                                "Pause Young (Concurrent Start) (System.gc())",
                                "Concurrent Mark Cycle",
                                "Pause Remark",
                                "Pause Cleanup")),
                Arguments.of(
                        "ZGC: concurrent mark and concurrent relocation between short pauses",
                        List.of("-XX:+UseZGC", "-Xmx128m"),
                        List.of("Pause Mark Start", "Concurrent Mark", "Pause Relocate Start", "Concurrent Relocate")),
                Arguments.of(
                        "Shenandoah: concurrent mark, evacuation and reference update between short pauses",
                        List.of("-XX:+UseShenandoahGC", "-Xmx64m"),
                        List.of(
                                "Pause Init Mark",
                                "Concurrent marking",
                                "Pause Final Mark",
                                "Concurrent evacuation",
                                "Concurrent update references")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("collectors")
    @DisplayName("M09 §3 · each collector's log names the algorithm it runs")
    void collectorLog_namesItsAlgorithm(String name, List<String> collector, List<String> expected) throws Exception {
        List<String> options = Stream.concat(collector.stream(), Stream.of("-Xlog:gc,gc+phases=info"))
                .toList();

        var result = ChildJvm.run(AlgorithmWorkload.class.getName(), options, List.of());

        assumeFalse(
                result.lines().stream().anyMatch(line -> line.contains("Unrecognized VM option")),
                "collector not built into this JDK");
        assertThat(result.exitCode()).isZero();
        expected.forEach(fragment -> assertThat(result.lines())
                .as(fragment)
                .anySatisfy(line -> assertThat(line).contains(fragment)));
    }

    @Test
    @DisplayName("M09 §3 · the removed CMS flag stops a Java 25 JVM at start-up")
    void cmsFlag_isRejected() throws Exception {
        var result = ChildJvm.run(AlgorithmWorkload.class.getName(), List.of("-XX:+UseConcMarkSweepGC"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).contains("Unrecognized VM option 'UseConcMarkSweepGC'"));
    }
}
