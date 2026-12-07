package dev.interview.jvm.m09.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.OperatingSystemMXBean;
import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// Which collector a JDK 25 JVM runs, with and without selection flags (child JVMs; ChildJvm strips the
// container's JAVA_TOOL_OPTIONS, so only the options below reach the child).
class CollectorSelectionTest {

    private static final long SERVER_CLASS_MEMORY = 1792L * 1024 * 1024;

    private static ChildJvm.Result probe(List<String> options) throws Exception {
        return ChildJvm.run(SelectionProbe.class.getName(), options, List.of());
    }

    @Test
    @DisplayName("M09 §4 · with one active processor the JVM picks Serial, with four it picks G1")
    void ergonomicChoice_followsTheProcessorCount() throws Exception {
        var one = probe(List.of("-XX:ActiveProcessorCount=1", "-Xlog:gc"));
        var four = probe(List.of("-XX:ActiveProcessorCount=4", "-Xlog:gc"));

        assertThat(one.lines()).first().satisfies(line -> assertThat(line).endsWith("[gc] Using Serial"));
        assertThat(one.lines()).contains("running: SERIAL");
        assertThat(four.lines()).first().satisfies(line -> assertThat(line).endsWith("[gc] Using G1"));
        assertThat(four.lines()).contains("running: G1");
    }

    @Test
    @DisplayName("M09 §4 · MaxRAM does not change the pick: the server-class test reads physical memory")
    void maxRam_doesNotChangeTheChoice() throws Exception {
        long physical =
                ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize();
        assumeTrue(physical >= SERVER_CLASS_MEMORY, "needs a machine with at least 1792 MB");

        var result = probe(List.of("-XX:ActiveProcessorCount=4", "-XX:MaxRAM=1g"));

        assertThat(result.lines()).contains("running: G1");
    }

    @Test
    @DisplayName("M09 §4 · PrintFlagsFinal tells a picked collector ({ergonomic}) from a chosen one ({command line})")
    void printFlagsFinal_showsWhoChoseTheCollector() throws Exception {
        var picked = PrintedFlags.of(List.of("-XX:ActiveProcessorCount=1"));
        var chosen = PrintedFlags.of(List.of("-XX:ActiveProcessorCount=1", "-XX:+UseG1GC"));

        assertThat(picked.get("UseSerialGC").value()).isEqualTo("true");
        assertThat(picked.get("UseSerialGC").origin()).isEqualTo("ergonomic");
        assertThat(chosen.get("UseG1GC").origin()).isEqualTo("command line");
        assertThat(chosen.get("UseSerialGC").value()).isEqualTo("false");
    }

    static Stream<Arguments> selectionFlags() {
        return Stream.of(
                Arguments.of(List.of("-XX:+UseSerialGC"), "Serial", RunningCollector.SERIAL),
                Arguments.of(List.of("-XX:+UseParallelGC"), "Parallel", RunningCollector.PARALLEL),
                Arguments.of(List.of("-XX:+UseG1GC"), "G1", RunningCollector.G1),
                Arguments.of(List.of("-XX:+UseZGC"), "The Z Garbage Collector", RunningCollector.ZGC),
                Arguments.of(List.of("-XX:+UseShenandoahGC"), "Shenandoah", RunningCollector.SHENANDOAH),
                Arguments.of(
                        List.of("-XX:+UnlockExperimentalVMOptions", "-XX:+UseEpsilonGC"),
                        "Epsilon",
                        RunningCollector.EPSILON));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("selectionFlags")
    @DisplayName("M09 §4 · each selection flag runs its collector, even on one processor")
    void selectionFlag_overridesTheErgonomicChoice(List<String> flags, String logName, RunningCollector expected)
            throws Exception {
        List<String> options = Stream.concat(Stream.of("-XX:ActiveProcessorCount=1", "-Xlog:gc"), flags.stream())
                .toList();

        var result = probe(options);

        assumeFalse(
                result.lines().stream().anyMatch(line -> line.contains("not supported")),
                "collector not built into this JDK");
        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).endsWith("[gc] Using " + logName));
        assertThat(result.lines()).contains("running: " + expected);
    }

    @Test
    @DisplayName("M09 §4 · Epsilon is experimental: without the unlock flag the JVM does not start")
    void epsilon_needsTheUnlockFlag() throws Exception {
        var result = probe(List.of("-XX:+UseEpsilonGC"));

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line)
                        .contains("VM option 'UseEpsilonGC' is experimental and must be enabled via "
                                + "-XX:+UnlockExperimentalVMOptions"));
    }

    @Test
    @DisplayName("M09 §4 · two selection flags stop the JVM: one collector per JVM")
    void twoSelectionFlags_areRejected() throws Exception {
        var result = probe(List.of("-XX:+UseG1GC", "-XX:+UseParallelGC"));

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("Multiple garbage collectors selected");
    }

    @Test
    @DisplayName("M09 §4 · JDK 25 ignores ZGenerational with a warning and rejects UseParallelOldGC")
    void retiredFlags_warnOrFail() throws Exception {
        var zgc = probe(List.of("-XX:+UseZGC", "-XX:-ZGenerational"));
        var parallelOld = probe(List.of("-XX:+UseParallelGC", "-XX:-UseParallelOldGC"));

        assertThat(zgc.exitCode()).isZero();
        assertThat(zgc.lines())
                .anySatisfy(line ->
                        assertThat(line).contains("Ignoring option ZGenerational; support was removed in 24.0"));
        assertThat(zgc.lines()).contains("running: ZGC");
        assertThat(parallelOld.exitCode()).isNotZero();
        assertThat(parallelOld.lines()).contains("Unrecognized VM option 'UseParallelOldGC'");
    }
}
