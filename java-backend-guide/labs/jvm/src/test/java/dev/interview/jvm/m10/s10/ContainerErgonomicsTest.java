package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// R4: -XX:ActiveProcessorCount stands in for a container CPU limit (HotSpot rounds a fractional quota up, so a
// 0.5-CPU limit is seen as 1). The common pool's parallelism is availableProcessors() - 1, at least 1.
class ContainerErgonomicsTest {

    @ParameterizedTest(name = "{0} CPU(s) seen → common pool parallelism {1}")
    @CsvSource({"1, 1", "2, 1", "4, 3"})
    @DisplayName("M10 §10 · with -XX:ActiveProcessorCount=n, availableProcessors() returns n and the common pool's"
            + " parallelism follows")
    void processorsAndCommonPool(int cpus, int parallelism) throws Exception {
        List<String> lines = probe(cpus);

        assertThat(lines).contains("processors=" + cpus, "common_parallelism=" + parallelism);
    }

    @Test
    @DisplayName("M10 §10 · on one CPU, Java 25 still runs supplyAsync on the common pool (no thread per task)")
    void asyncTasksUseTheCommonPoolOnOneCpu() throws Exception {
        List<String> lines = probe(1);

        assertThat(lines)
                .anySatisfy(line -> assertThat(line).startsWith("async_thread=ForkJoinPool.commonPool-worker-"));
    }

    @Test
    @DisplayName("M10 §10 · JDK 25 no longer accepts -XX:+UseContainerCpuShares")
    void cpuSharesFlagIsGone() throws Exception {
        var result = ChildJvm.run(ProcessorsProbe.class.getName(), List.of("-XX:+UseContainerCpuShares"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).contains("Unrecognized VM option 'UseContainerCpuShares'");
    }

    @Test
    @DisplayName("M10 §10 · Runtime.maxMemory() is the maximum heap, not what the process may use")
    void maxMemoryIsTheHeap() throws Exception {
        var result = ChildJvm.run(ProcessorsProbe.class.getName(), List.of("-Xmx64m"), List.of());

        long maxMemory = result.lines().stream()
                .filter(line -> line.startsWith("max_memory="))
                .mapToLong(line -> Long.parseLong(line.substring("max_memory=".length())))
                .findFirst()
                .orElseThrow();
        assertThat(maxMemory).isLessThanOrEqualTo(64L * 1024 * 1024).isGreaterThan(32L * 1024 * 1024);
    }

    private static List<String> probe(int cpus) throws Exception {
        var result =
                ChildJvm.run(ProcessorsProbe.class.getName(), List.of("-XX:ActiveProcessorCount=" + cpus), List.of());
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }
}
