package dev.interview.concurrency.m13.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CommonPoolSettingsTest {

    private static final String PARALLELISM = "-Djava.util.concurrent.ForkJoinPool.common.parallelism=";

    @ParameterizedTest(name = "{0} CPUs → parallelism {1}")
    @CsvSource({"4, 3", "2, 1", "1, 1"})
    @DisplayName("M13 §7 · the common pool's parallelism is availableProcessors - 1, and at least 1")
    void parallelismFollowsTheCpuCount(int cpus, int expected) throws Exception {
        assertThat(probe(List.of("-XX:ActiveProcessorCount=" + cpus))).contains("parallelism=" + expected);
    }

    @Test
    @DisplayName("M13 §7 · the parallelism system property overrides the CPU count, and an unparsable value is ignored")
    void systemPropertyOverrides() throws Exception {
        assertThat(probe(List.of("-XX:ActiveProcessorCount=4", PARALLELISM + "2")))
                .contains("parallelism=2");
        assertThat(probe(List.of("-XX:ActiveProcessorCount=4", PARALLELISM + "lots")))
                .contains("parallelism=3");
    }

    @Test
    @DisplayName("M13 §7 · setParallelism resizes the common pool unless the system property fixed its size")
    void setParallelism() throws Exception {
        assertThat(probe(List.of("-XX:ActiveProcessorCount=4"), "set")).contains("set=previous 3 now 2");
        assertThat(probe(List.of(PARALLELISM + "3"), "set"))
                .contains("set=UnsupportedOperationException: Cannot override System property");
    }

    @Test
    @DisplayName(
            "M13 §7 · CompletableFuture runs async stages in the common pool even at parallelism 1, and lifts 0 to 2")
    void completableFutureAndSmallCommonPools() throws Exception {
        assertThat(probe(List.of("-XX:ActiveProcessorCount=1"), "async"))
                .contains("parallelism=1", "parallelismAfterAsync=1")
                .anyMatch(line -> line.matches("asyncThread=ForkJoinPool\\.commonPool-worker-\\d+"));
        // Property 0 means "no workers"; getParallelism() reports at least 1, and CompletableFuture raises it to 2.
        assertThat(probe(List.of(PARALLELISM + "0"), "async"))
                .contains("parallelism=1", "parallelismAfterAsync=2")
                .anyMatch(line -> line.matches("asyncThread=ForkJoinPool\\.commonPool-worker-\\d+"));
    }

    @Test
    @DisplayName("M13 §7 · with no spare allowed, join() in the common pool throws while a queue's take() just blocks")
    void noSpareThreads() throws Exception {
        List<String> lines = probe(
                List.of("-XX:ActiveProcessorCount=2", "-Djava.util.concurrent.ForkJoinPool.common.maximumSpares=0"),
                "block");

        assertThat(lines)
                .contains(
                        "parallelism=1",
                        "join=RejectedExecutionException: Thread limit exceeded replacing blocked worker",
                        "take=item");
    }

    private static List<String> probe(List<String> jvmOptions, String... probes)
            throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(CommonPoolSettingsProbe.class.getName(), jvmOptions, List.of(probes));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }
}
