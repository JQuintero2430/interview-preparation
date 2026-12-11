package dev.interview.jvm.m10.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine;
import dev.interview.jvm.support.ChildJvm;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Two ways compiled code is thrown away, observed in DeoptimizationProbe: an uncommon trap when a branch C2 compiled
// as "never taken" is taken, and dependency invalidation when a class load breaks what class hierarchy analysis
// assumed. Only the probe's own methods are compiled (CompileOnly), so the lines are about them alone.
class DeoptimizationTest {

    private static final String PROBE = DeoptimizationProbe.class.getName();

    @Test
    @DisplayName("M10 §2 · taking a never-taken branch hits an unstable_if trap: the C2 code is made not entrant and"
            + " the method is compiled again")
    void neverTakenBranch_deoptimizesAndRecompiles() throws Exception {
        List<String> output = run("branch", "classify", List.of("-Xlog:deoptimization=debug"));
        List<String> afterBranch = output.subList(output.indexOf("taking the rare branch"), output.size());

        assertThat(UncommonTrap.inMethod(afterBranch, PROBE + ".classify"))
                .singleElement()
                .satisfies(trap -> {
                    assertThat(trap.reason()).isEqualTo("unstable_if");
                    assertThat(trap.action()).isEqualTo("reinterpret");
                    assertThat(trap.level()).isEqualTo(4);
                });
        List<CompilationLine> lines = CompilationLine.forMethod(afterBranch, PROBE + "::classify");
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .anySatisfy(line -> assertThat(line.message()).isEqualTo("made not entrant: uncommon trap"));
        assertThat(lines)
                .filteredOn(CompilationLine::installedCode)
                .extracting(CompilationLine::tier)
                .contains(4);
    }

    @Test
    @DisplayName("M10 §2 · loading a second subclass invalidates code inlined under class hierarchy analysis, with no"
            + " trap")
    void subclassLoad_invalidatesChaCode() throws Exception {
        List<String> output =
                run("subclass", "checkout", List.of("-XX:+UnlockDiagnosticVMOptions", "-XX:+PrintInlining"));
        int load = output.indexOf("loading a subclass");

        assertThat(InliningDecision.forCallee(output.subList(0, load), PROBE + "$Discount::apply"))
                .extracting(InliningDecision::message)
                .contains("inline (hot)");
        assertThat(CompilationLine.forMethod(output.subList(load, output.size()), PROBE + "::checkout"))
                .anySatisfy(line -> {
                    assertThat(line.tier()).isEqualTo(4);
                    assertThat(line.message()).isEqualTo("made not entrant: marked for deoptimization");
                });
    }

    @Test
    @DisplayName("M10 §2 · JFR records the trap as a jdk.Deoptimization event with its reason, action and bytecode")
    void flightRecorder_recordsTheTrap(@TempDir Path directory) throws Exception {
        String file = directory.resolve("deopt.jfr").toString();
        ChildJvm.Result result = ChildJvm.run(
                PROBE,
                List.of("-XX:CompileCommand=quiet", "-XX:CompileOnly=" + PROBE + "::classify"),
                List.of("jfr", file));

        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        assertThat(result.lines()).contains("event classify unstable_if reinterpret ifge c2");
    }

    private static List<String> run(String mode, String method, List<String> extraOptions) throws Exception {
        List<String> options = new ArrayList<>(extraOptions);
        options.addAll(List.of(
                "-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + PROBE + "::" + method));
        ChildJvm.Result result = ChildJvm.run(PROBE, options, List.of(mode));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result.lines();
    }
}
