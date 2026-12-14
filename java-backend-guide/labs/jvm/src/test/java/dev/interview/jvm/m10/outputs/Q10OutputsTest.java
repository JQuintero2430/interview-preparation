package dev.interview.jvm.m10.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine;
import dev.interview.jvm.m10.s02.UncommonTrap;
import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Question-bank claims of M10 (QB-M10-01 onwards). JIT decisions are fixed per JVM and depend on timing and load,
// so every program runs in a fresh child JVM and the tests assert invariants (M10 plan §1 "Nondeterminism"): the
// order of installed tiers, the OSR bytecode index, trap reasons and counts with a margin; never a compile id or a
// timestamp.
class Q10OutputsTest {

    private static final String Q02 = Q10_02.class.getName();
    private static final String DISCOUNT = Q02 + "::discount";
    private static final String SETTLE = Q02 + "::settle";
    private static final int SETTLE_LOOP_HEADER_BCI = 4;

    private static final String Q04 = Q10_04.class.getName();
    private static final int ROUNDS = 12;
    private static final List<String> TRAP_LOG = List.of("-Xlog:deoptimization=debug");
    private static final List<String> FULL_TRACES = List.of("-XX:-OmitStackTraceInFastThrow");

    private static final Pattern CREATE_VM = Pattern.compile("\\[startuptime\\] Create VM, (\\d+\\.\\d+) secs$");

    @Test
    @DisplayName("Q10.02 · the program prints its two results whatever the JIT does")
    void q10_02_results() throws Exception {
        assertThat(runQ02().lines()).contains("450000000000", "257142858");
    }

    @Test
    @DisplayName("Q10.02 · discount: C1 (tier 3, or tier 2 when C1 is late), then tier 4, and every C1 version retired"
            + " with \"made not entrant: not used\"")
    void q10_02_hotMethod() throws Exception {
        List<CompilationLine> lines = CompilationLine.forMethod(runQ02().lines(), DISCOUNT);

        List<Integer> installed = lines.stream()
                .filter(CompilationLine::installedCode)
                .map(CompilationLine::tier)
                .toList();
        assertThat(installed).isIn(List.of(3, 4), List.of(2, 4), List.of(2, 3, 4));
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .allSatisfy(line -> assertThat(line.message()).isEqualTo("made not entrant: not used"))
                .extracting(CompilationLine::tier)
                .containsExactlyElementsOf(installed.subList(0, installed.size() - 1));
        assertThat(lines).noneMatch(CompilationLine::isOsr);
    }

    @Test
    @DisplayName("Q10.02 · settle: OSR compilations marked % at the loop header (@ 4), a tier-4 OSR version, and that"
            + " version retired by an uncommon trap when the loop exits")
    void q10_02_longLoop() throws Exception {
        List<CompilationLine> lines = CompilationLine.forMethod(runQ02().lines(), SETTLE);
        List<CompilationLine> osr =
                lines.stream().filter(CompilationLine::isOsr).toList();

        assertThat(osr)
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line.osrBci()).isEqualTo(SETTLE_LOOP_HEADER_BCI));
        assertThat(osr)
                .filteredOn(CompilationLine::installedCode)
                .extracting(CompilationLine::tier)
                .contains(4);
        assertThat(osr)
                .filteredOn(line -> line.tier() == 4)
                .filteredOn(CompilationLine::madeNotEntrant)
                .extracting(CompilationLine::message)
                .containsExactly("made not entrant: uncommon trap");
    }

    @Test
    @DisplayName("Q10.04 · with -XX:-OmitStackTraceInFastThrow nearly every rare call of rateFor is an uncommon trap:"
            + " range_check, and from the second on with action none")
    void q10_04_everyRareCallDeoptimizes() throws Exception {
        List<String> output = runQ04("review", "rateFor", concat(FULL_TRACES, TRAP_LOG));
        List<UncommonTrap> traps = UncommonTrap.inMethod(output, Q04 + ".rateFor");

        assertThat(traps)
                .as("traps: %s", traps)
                .hasSizeGreaterThanOrEqualTo(ROUNDS - 2)
                .allSatisfy(trap -> assertThat(trap.reason()).isEqualTo("range_check"));
        assertThat(traps).filteredOn(trap -> trap.action().equals("none")).hasSizeGreaterThanOrEqualTo(ROUNDS - 3);
        assertThat(output)
                .filteredOn(line -> line.startsWith("logged: "))
                .allSatisfy(line ->
                        assertThat(line).isEqualTo("logged: 2 frames, message Index 7 out of bounds for length 3"));
    }

    @Test
    @DisplayName("Q10.04 · the fix deoptimizes at most once for the rare branch and returns the same results")
    void q10_04_fixTrapsAtMostOnce() throws Exception {
        List<String> fixed = runQ04("fixed", "rateForChecked", concat(FULL_TRACES, TRAP_LOG));
        List<String> review = runQ04("review", "rateFor", FULL_TRACES);

        assertThat(UncommonTrap.inMethod(fixed, Q04 + ".rateForChecked")).hasSizeLessThanOrEqualTo(1);
        assertThat(sumLine(fixed)).isEqualTo(sumLine(review));
    }

    @Test
    @DisplayName("Q10.04 · with the default flags the traps stop, and the exception caught at the end has no stack"
            + " trace and no message")
    void q10_04_defaultFlagsLoseTheStackTrace() throws Exception {
        List<String> output = runQ04("review", "rateFor", TRAP_LOG);
        List<String> logged =
                output.stream().filter(line -> line.startsWith("logged: ")).toList();

        assertThat(UncommonTrap.inMethod(output, Q04 + ".rateFor")).hasSizeLessThanOrEqualTo(3);
        assertThat(logged).hasSize(ROUNDS);
        assertThat(logged.getFirst()).isEqualTo("logged: 2 frames, message Index 7 out of bounds for length 3");
        assertThat(logged.getLast()).isEqualTo("logged: 0 frames, message null");
    }

    @Test
    @DisplayName("Q10.08 · -Xlog:startuptime reports the JVM's own creation (\"Create VM\") in well under a second")
    void q10_08_createVmIsFast() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q10_08.class.getName(), List.of("-Xlog:startuptime"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).contains("ready 2997");
        double seconds = result.lines().stream()
                .map(CREATE_VM::matcher)
                .filter(Matcher::find)
                .map(matcher -> Double.parseDouble(matcher.group(1)))
                .findFirst()
                .orElseThrow();
        assertThat(seconds).isLessThan(1.0);
    }

    private static ChildJvm.Result runQ02() throws Exception {
        List<String> options = List.of(
                "-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + DISCOUNT + "," + SETTLE);
        ChildJvm.Result result = ChildJvm.run(Q02, options, List.of());
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result;
    }

    private static List<String> runQ04(String mode, String method, List<String> extraOptions) throws Exception {
        List<String> options =
                concat(extraOptions, List.of("-XX:CompileCommand=quiet", "-XX:CompileOnly=" + Q04 + "::" + method));
        ChildJvm.Result result = ChildJvm.run(Q04, options, List.of(mode, String.valueOf(ROUNDS)));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result.lines();
    }

    private static String sumLine(List<String> output) {
        return output.stream()
                .filter(line -> line.startsWith("sum "))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
