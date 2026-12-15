package dev.interview.jvm.m10.ex1;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Collection;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openjdk.jmh.results.Result;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.OptionsBuilder;
import org.openjdk.jmh.runner.options.TimeValue;

// Exercise 10.1, criteria 1 to 4. Criteria 1 to 3 are structural and read SumBenchmark by reflection; each also
// shows the rule rejecting TrapSumBenchmark, so a rule that accepts everything cannot pass. Criterion 4 runs JMH
// itself with short iterations and asserts allocation per operation, which does not depend on the machine's
// speed, never a time (STYLE-GUIDE §7.5).
class SumBenchmarkTest {

    private static final TimeValue SHORT = TimeValue.milliseconds(300);

    @Test
    @DisplayName("Ex10.1 · (1) every @Benchmark method returns its result or consumes it in a Blackhole")
    void resultsAreConsumed() {
        assertThat(BenchmarkRule.RESULTS_ARE_CONSUMED.violations(SumBenchmark.class))
                .isEmpty();
        assertThat(BenchmarkRule.RESULTS_ARE_CONSUMED.violations(TrapSumBenchmark.class))
                .containsExactlyInAnyOrder(
                        "boxedStream returns void and takes no Blackhole",
                        "arrayLoop returns void and takes no Blackhole");
    }

    @Test
    @DisplayName("Ex10.1 · (2) inputs live in a @State object filled in @Setup from a @Param size, never in constants")
    void inputsComeFromState() {
        assertThat(BenchmarkRule.INPUTS_COME_FROM_STATE.violations(SumBenchmark.class))
                .isEmpty();
        assertThat(BenchmarkRule.INPUTS_COME_FROM_STATE.violations(TrapSumBenchmark.class))
                .containsExactlyInAnyOrder(
                        "no @State class holds the inputs",
                        "no non-final @Param field sets the input size",
                        "no @Setup method builds the inputs",
                        "AMOUNTS is a static or final input field",
                        "BOXED is a static or final input field");
    }

    @Test
    @DisplayName("Ex10.1 · (2) inputs may also live in a separate @State class that the benchmark methods receive")
    void inputsMayComeFromAParameterState() {
        assertThat(BenchmarkRule.INPUTS_COME_FROM_STATE.violations(SharedStateSumBenchmark.class))
                .isEmpty();
        assertThat(BenchmarkRule.RESULTS_ARE_CONSUMED.violations(SharedStateSumBenchmark.class))
                .isEmpty();
        assertThat(BenchmarkRule.RUN_SHAPE_IS_DECLARED.violations(SharedStateSumBenchmark.class))
                .isEmpty();
    }

    @Test
    @DisplayName("Ex10.1 · (3) the class declares at least one fork and explicit warm-up and measurement iterations")
    void runShapeIsDeclared() {
        assertThat(BenchmarkRule.RUN_SHAPE_IS_DECLARED.violations(SumBenchmark.class))
                .isEmpty();
        assertThat(BenchmarkRule.RUN_SHAPE_IS_DECLARED.violations(TrapSumBenchmark.class))
                .containsExactlyInAnyOrder(
                        "no @Fork with at least one fork",
                        "no @Warmup with explicit iterations",
                        "no @Measurement with explicit iterations");
    }

    @Test
    @DisplayName("Ex10.1 · (4) a short run with -prof gc scores both methods at every size; the array loop allocates"
            + " 0 B/op and the boxed stream more than 1 B per element")
    void gcProfilerRunSeparatesTheTwoSums(@TempDir Path workDir) throws Exception {
        Collection<RunResult> results = new Runner(new OptionsBuilder()
                        .include(Pattern.quote(SumBenchmark.class.getName() + "."))
                        .forks(1)
                        .warmupIterations(2)
                        .warmupTime(SHORT)
                        .measurementIterations(3)
                        .measurementTime(SHORT)
                        .addProfiler("gc")
                        .shouldFailOnError(true)
                        .output(workDir.resolve("jmh.log").toString())
                        .build())
                .run();

        assertThat(results)
                .extracting(SumBenchmarkTest::label)
                .containsExactlyInAnyOrder(
                        "arrayLoop@1000", "arrayLoop@100000", "boxedStream@1000", "boxedStream@100000");
        assertThat(results)
                .allSatisfy(run -> assertThat(run.getPrimaryResult().getScore()).isPositive());
        assertThat(results).allSatisfy(SumBenchmarkTest::assertAllocation);
    }

    // Within JMH's rounding, "0 B/op" is a value below one byte: JMH prints it as ≈ 10⁻³ (§4's manual run).
    private static void assertAllocation(RunResult run) {
        double bytesPerOperation = bytesPerOperation(run);
        if (method(run).equals("arrayLoop")) {
            assertThat(bytesPerOperation).as(label(run)).isLessThan(1.0);
        } else {
            assertThat(bytesPerOperation).as(label(run)).isGreaterThan(size(run));
        }
    }

    private static double bytesPerOperation(RunResult run) {
        Result<?> normalized = run.getSecondaryResults().get("gc.alloc.rate.norm");
        return normalized == null ? 0.0 : normalized.getScore(); // JMH omits it when nothing was allocated
    }

    private static String label(RunResult run) {
        return method(run) + "@" + size(run);
    }

    private static String method(RunResult run) {
        String benchmark = run.getParams().getBenchmark();
        return benchmark.substring(benchmark.lastIndexOf('.') + 1);
    }

    private static int size(RunResult run) {
        return Integer.parseInt(run.getParams().getParam("size"));
    }
}
