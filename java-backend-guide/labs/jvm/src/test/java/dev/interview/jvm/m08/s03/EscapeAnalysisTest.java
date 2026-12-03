package dev.interview.jvm.m08.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// JIT effects are not deterministic (STYLE-GUIDE §7.5), so each test asserts a wide invariant: a loop whose Point is
// allocated costs at least 28 bytes per iteration (one Point is 32), and a loop whose allocation was removed costs
// under 16 (half a Point). In the task's runs the values were exactly 32 and 0, 8 runs out of 8.
class EscapeAnalysisTest {

    private static final double ALLOCATED = 28;
    private static final double REMOVED = 16;
    private static final String DONT_INLINE_CALLEE =
            "-XX:CompileCommand=dontinline," + LoopShape.class.getName() + "::sumOf";

    @Test
    @DisplayName("M08 §3 · after warm-up, C2 removes the allocation of a Point that never leaves the loop")
    void nonEscapingAllocationIsRemoved() throws Exception {
        assertThat(bytesPerIteration(LoopShape.NON_ESCAPING)).isLessThan(REMOVED);
    }

    @Test
    @DisplayName("M08 §3 · with escape analysis off, a hot loop allocates every temporary")
    void escapeAnalysisOffAllocatesEveryPoint() throws Exception {
        assertThat(bytesPerIteration(LoopShape.NON_ESCAPING, "-XX:-DoEscapeAnalysis"))
                .isGreaterThanOrEqualTo(ALLOCATED);
    }

    @Test
    @DisplayName("M08 §3 · with C1 only (-XX:TieredStopAtLevel=1) or the interpreter only (-Xint) every temporary is"
            + " allocated")
    void c1AndInterpreterDoNotRemoveAllocations() throws Exception {
        assertThat(bytesPerIteration(LoopShape.NON_ESCAPING, "-XX:TieredStopAtLevel=1"))
                .isGreaterThanOrEqualTo(ALLOCATED);
        assertThat(bytesPerIteration(LoopShape.NON_ESCAPING, "-Xint")).isGreaterThanOrEqualTo(ALLOCATED);
    }

    @Test
    @DisplayName("M08 §3 · a Point stored in a static field is allocated even with escape analysis on")
    void globallyEscapingPointIsAllocated() throws Exception {
        assertThat(bytesPerIteration(LoopShape.STORED_IN_STATIC_FIELD)).isGreaterThanOrEqualTo(ALLOCATED);
    }

    @Test
    @DisplayName("M08 §3 · a Point passed to an inlined method is removed, and allocated when the method is not"
            + " inlined")
    void inliningDecidesWhetherAnArgumentEscapes() throws Exception {
        assertThat(bytesPerIteration(LoopShape.PASSED_TO_CALLEE)).isLessThan(REMOVED);
        assertThat(bytesPerIteration(LoopShape.PASSED_TO_CALLEE, "-XX:CompileCommand=quiet", DONT_INLINE_CALLEE))
                .isGreaterThanOrEqualTo(ALLOCATED);
    }

    private static double bytesPerIteration(LoopShape shape, String... jvmOptions) throws Exception {
        List<String> options = new ArrayList<>(List.of(jvmOptions));
        ChildJvm.Result result = ChildJvm.run(AllocationProbe.class.getName(), options, List.of(shape.name()));
        assertThat(result.exitCode()).as("child output: %s", result.lines()).isZero();
        String line = result.lines().stream()
                .filter(l -> l.startsWith("bytesPerIteration="))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no measurement in " + result.lines()));
        return Double.parseDouble(line.substring("bytesPerIteration=".length()));
    }
}
