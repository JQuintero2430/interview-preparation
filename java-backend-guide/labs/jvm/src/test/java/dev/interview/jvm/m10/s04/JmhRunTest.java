package dev.interview.jvm.m10.s04;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;

// §4 claims checked by running JMH itself (route R7). Scores depend on the machine, so the tests assert structure
// (which results exist, whether an operation allocates, which process ran a fork) and, for dead code, only a ratio
// far wider than run-to-run noise (STYLE-GUIDE §7.5).
class JmhRunTest {

    // Dead-code elimination leaves the discarded variant close to an empty method; with the call kept, Math.log
    // costs several times more. The margin is deliberately loose: it holds on any machine where the JIT removes the
    // call, and fails only if the call survives.
    private static final double DEAD_CODE_MARGIN = 3.0;

    @Test
    @DisplayName(
            "M10 §4 · a benchmark whose result is discarded scores far lower time per operation than one that returns it")
    void discardedResultIsMeasuredAsAlmostNothing(@TempDir Path workDir) throws Exception {
        Map<String, Double> scores = byMethod(
                new Runner(ShortRuns.of(DeadCodeBenchmark.class, workDir).build()).run());

        assertThat(scores.get("returned")).isGreaterThan(DEAD_CODE_MARGIN * scores.get("discarded"));
    }

    @Test
    @DisplayName("M10 §4 · -prof gc reports zero bytes per operation for a primitive loop and more for a boxed stream")
    void gcProfilerSeparatesAllocatingCode(@TempDir Path workDir) throws Exception {
        Collection<RunResult> results = new Runner(ShortRuns.of(AllocationBenchmark.class, workDir)
                        .addProfiler("gc")
                        .build())
                .run();

        assertThat(bytesPerOperation(results, "primitiveLoop")).isLessThan(1.0);
        assertThat(bytesPerOperation(results, "boxedStream")).isGreaterThan(1_000.0);
    }

    @Test
    @DisplayName("M10 §4 · each fork runs in a fresh JVM")
    void everyForkIsANewProcess(@TempDir Path workDir) throws Exception {
        Path forkDir = Files.createDirectory(workDir.resolve("forks"));
        new Runner(ShortRuns.of(ForkIdentityBenchmark.class, workDir)
                        .forks(2)
                        .jvmArgsAppend("-D" + ForkIdentityBenchmark.DIRECTORY_PROPERTY + "=" + forkDir)
                        .build())
                .run();

        List<String> pids = recordedPids(forkDir);
        assertThat(pids)
                .hasSize(2)
                .doesNotContain(Long.toString(ProcessHandle.current().pid()));
    }

    @Test
    @DisplayName("M10 §4 · JMH reports a score error only from three measurement iterations on")
    void errorNeedsThreeIterations(@TempDir Path workDir) throws Exception {
        String returnedOnly = DeadCodeBenchmark.class.getName() + "\\.returned$";
        Result<?> two = primary(new Runner(ShortRuns.of(returnedOnly, workDir)
                        .measurementIterations(2)
                        .build())
                .run());
        Result<?> three = primary(new Runner(ShortRuns.of(returnedOnly, workDir).build()).run());

        assertThat(two.getScoreError()).isNaN();
        assertThat(three.getScoreError()).isFinite().isNotNegative();
    }

    private static Map<String, Double> byMethod(Collection<RunResult> results) {
        return results.stream()
                .collect(Collectors.toMap(
                        JmhRunTest::methodName, run -> run.getPrimaryResult().getScore()));
    }

    private static double bytesPerOperation(Collection<RunResult> results, String method) {
        RunResult run = results.stream()
                .filter(candidate -> methodName(candidate).equals(method))
                .findFirst()
                .orElseThrow();
        Result<?> normalized = run.getSecondaryResults().get("gc.alloc.rate.norm");
        return normalized == null ? 0.0 : normalized.getScore(); // JMH omits it when nothing was allocated
    }

    private static Result<?> primary(Collection<RunResult> results) {
        assertThat(results).hasSize(1);
        return results.iterator().next().getPrimaryResult();
    }

    private static String methodName(RunResult run) {
        String benchmark = run.getParams().getBenchmark();
        return benchmark.substring(benchmark.lastIndexOf('.') + 1);
    }

    private static List<String> recordedPids(Path forkDir) throws Exception {
        try (Stream<Path> files = Files.list(forkDir)) {
            return files.map(file -> file.getFileName().toString().replace(".pid", ""))
                    .toList();
        }
    }
}
