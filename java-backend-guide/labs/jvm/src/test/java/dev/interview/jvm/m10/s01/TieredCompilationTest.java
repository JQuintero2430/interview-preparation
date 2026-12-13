package dev.interview.jvm.m10.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// What -XX:+PrintCompilation shows for one hot method and one long loop, under the default tiered policy, with
// -XX:TieredStopAtLevel=1 and with -Xint. CompileOnly keeps the output to the probe's methods (plus the native
// method-handle wrappers HotSpot always prints); "quiet" drops the line that echoes the command.
class TieredCompilationTest {

    private static final String SQUARE = TieredProbe.class.getName() + "::square";
    private static final String MIX_LOOP = TieredProbe.class.getName() + "::mixLoop";

    // Usually 3 then 4. On a loaded machine C1 may pick the queued tier-3 task up only after the interpreter has
    // profiled the method, and then compiles it at tier 2 (CompilationPolicy::select_task), so 2 then 4 (or 2, 3, 4)
    // is also permitted. What never changes: C2 code comes last and every C1 version is retired.
    @Test
    @DisplayName("M10 §1 · a hot method is compiled by C1 (tier 3, or tier 2 when C1 is late) and then at tier 4,"
            + " which retires the C1 code")
    void hotMethod_goesFromC1ToTier4() throws Exception {
        List<CompilationLine> lines = compilations("calls", SQUARE, List.of());

        List<Integer> compiledTiers = lines.stream()
                .filter(CompilationLine::installedCode)
                .map(CompilationLine::tier)
                .toList();
        assertThat(compiledTiers).isIn(List.of(3, 4), List.of(2, 4), List.of(2, 3, 4));
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .extracting(CompilationLine::tier)
                .containsExactlyElementsOf(compiledTiers.subList(0, compiledTiers.size() - 1));
    }

    @Test
    @DisplayName("M10 §1 · a long loop inside one call is compiled with on-stack replacement")
    void longLoop_isCompiledWithOnStackReplacement() throws Exception {
        List<CompilationLine> lines = compilations("loop", MIX_LOOP, List.of());

        assertThat(lines)
                .filteredOn(CompilationLine::installedCode)
                .filteredOn(CompilationLine::isOsr)
                .isNotEmpty()
                .allSatisfy(osr -> assertThat(osr.osrBci()).isNotNegative())
                .extracting(CompilationLine::tier)
                .contains(4);
    }

    @Test
    @DisplayName("M10 §1 · with -XX:TieredStopAtLevel=1 the hot method is compiled only by C1, at tier 1")
    void tieredStopAtLevel1_compilesOnlyWithC1() throws Exception {
        List<CompilationLine> lines = compilations("calls", SQUARE, List.of("-XX:TieredStopAtLevel=1"));

        assertThat(lines)
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line.tier()).isEqualTo(1));
    }

    @Test
    @DisplayName("M10 §1 · with -Xint nothing is compiled and the program prints the same result")
    void interpreterOnly_compilesNothing() throws Exception {
        ChildJvm.Result mixed = run("calls", SQUARE, List.of());
        ChildJvm.Result interpreted = run("calls", SQUARE, List.of("-Xint"));

        assertThat(CompilationLine.forMethod(interpreted.lines(), SQUARE)).isEmpty();
        assertThat(resultLine(interpreted)).isEqualTo(resultLine(mixed));
    }

    @Test
    @DisplayName("M10 §1 · -Xlog:jit+compilation logs the same compilations through unified logging, at info level")
    void unifiedLogging_logsTheSameCompilations() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                TieredProbe.class.getName(),
                List.of("-Xlog:jit+compilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + SQUARE),
                List.of("calls"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .filteredOn(line -> line.contains("[info][jit,compilation]") && line.contains(SQUARE))
                .hasSizeGreaterThanOrEqualTo(2)
                .anySatisfy(line -> assertThat(line).contains("       4       " + SQUARE));
    }

    private static List<CompilationLine> compilations(String mode, String method, List<String> extraOptions)
            throws Exception {
        return CompilationLine.forMethod(run(mode, method, extraOptions).lines(), method);
    }

    private static ChildJvm.Result run(String mode, String method, List<String> extraOptions) throws Exception {
        List<String> options = new ArrayList<>(extraOptions);
        options.addAll(List.of("-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + method));
        ChildJvm.Result result = ChildJvm.run(TieredProbe.class.getName(), options, List.of(mode));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result;
    }

    private static String resultLine(ChildJvm.Result result) {
        return result.lines().stream()
                .filter(line -> line.startsWith("result "))
                .findFirst()
                .orElseThrow();
    }
}
