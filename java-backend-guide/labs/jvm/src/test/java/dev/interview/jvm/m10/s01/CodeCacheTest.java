package dev.interview.jvm.m10.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CodeCacheTest {

    private static final long MIB = 1024 * 1024;
    private static final String GENERATED_APPLY = HugeMethodProbe.CLASS_NAME + "::apply";

    @Test
    @DisplayName("M10 §1 · with tiered compilation the code cache is about 240 MiB and segmented")
    void tiered_reserves240MiBInSegments() throws Exception {
        Map<String, PrintedFlags.Flag> flags = PrintedFlags.of(List.of());

        assertThat(flags.get("TieredCompilation").value()).isEqualTo("true");
        assertThat(flags.get("TieredStopAtLevel").value()).isEqualTo("4");
        assertThat(flags.get("SegmentedCodeCache").value()).isEqualTo("true");
        assertThat(Long.parseLong(flags.get("ReservedCodeCacheSize").value())).isBetween(240 * MIB, 241 * MIB);
    }

    @Test
    @DisplayName("M10 §1 · with C1 only the code cache is 48 MiB and not segmented")
    void c1Only_reserves48MiBInOneSegment() throws Exception {
        Map<String, PrintedFlags.Flag> flags = PrintedFlags.of(List.of("-XX:TieredStopAtLevel=1"));

        assertThat(flags.get("SegmentedCodeCache").value()).isEqualTo("false");
        assertThat(Long.parseLong(flags.get("ReservedCodeCacheSize").value())).isEqualTo(48 * MIB);
    }

    @Test
    @DisplayName("M10 §1 · -XX:+PrintCodeCache shows three code heaps with tiered compilation and one with C1 only")
    void printCodeCache_showsTheSegments() throws Exception {
        List<String> tiered = codeCacheReport(List.of());
        List<String> c1Only = codeCacheReport(List.of("-XX:TieredStopAtLevel=1"));

        assertThat(tiered)
                .filteredOn(line -> line.startsWith("CodeHeap '"))
                .extracting(line -> line.substring(0, line.indexOf(':')))
                .containsExactly(
                        "CodeHeap 'non-profiled nmethods'", "CodeHeap 'profiled nmethods'", "CodeHeap 'non-nmethods'");
        assertThat(c1Only).noneSatisfy(line -> assertThat(line).startsWith("CodeHeap '"));
        assertThat(c1Only).anySatisfy(line -> assertThat(line).startsWith("CodeCache: size=49152Kb"));
        assertThat(tiered).contains("Compilation: enabled, stopped_count=0, restarted_count=0");
    }

    @Test
    @DisplayName("M10 §1 · with -Xint the JVM starts no compiler threads")
    void interpreterOnly_hasNoCompilerThreads() throws Exception {
        Map<String, PrintedFlags.Flag> flags = PrintedFlags.of(List.of("-Xint"));

        assertThat(flags.get("UseCompiler").value()).isEqualTo("false");
        assertThat(flags.get("CICompilerCount").value()).isEqualTo("0");
    }

    private static List<String> codeCacheReport(List<String> extraOptions) throws Exception {
        List<String> options = new ArrayList<>(extraOptions);
        options.add("-XX:+PrintCodeCache");
        ChildJvm.Result result = ChildJvm.run(TieredProbe.class.getName(), options, List.of("calls"));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result.lines();
    }

    @Test
    @DisplayName("M10 §1 · a full code cache makes the JVM stop compiling and say so")
    void fullCodeCache_disablesTheCompiler() throws Exception {
        ChildJvm.Result result =
                ChildJvm.run(CodeCacheFiller.class.getName(), List.of("-XX:ReservedCodeCacheSize=3m"), List.of("400"));

        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        assertThat(result.lines())
                .anySatisfy(line -> assertThat(line).endsWith("CodeCache is full. Compiler has been disabled."))
                .anySatisfy(line -> assertThat(line)
                        .endsWith("Try increasing the code cache size using -XX:ReservedCodeCacheSize="))
                .anySatisfy(line -> assertThat(line).startsWith("Compilation: disabled"));
    }

    @Test
    @DisplayName("M10 §1 · a method over 8,000 bytecode bytes is never compiled unless -XX:-DontCompileHugeMethods")
    void hugeMethod_staysInterpreted() throws Exception {
        ChildJvm.Result small = runGenerated(1_000, List.of());
        ChildJvm.Result huge = runGenerated(1_200, List.of());
        ChildJvm.Result hugeAllowed = runGenerated(1_200, List.of("-XX:-DontCompileHugeMethods"));

        assertThat(bytecodeBytes(small)).isLessThan(8_000);
        assertThat(bytecodeBytes(huge)).isGreaterThan(8_000);
        assertThat(CompilationLine.forMethod(small.lines(), GENERATED_APPLY)).isNotEmpty();
        assertThat(CompilationLine.forMethod(huge.lines(), GENERATED_APPLY)).isEmpty();
        assertThat(CompilationLine.forMethod(hugeAllowed.lines(), GENERATED_APPLY))
                .isNotEmpty();
    }

    @Test
    @DisplayName("M10 §1 · when C2 gives up on a method (COMPILE SKIPPED), C1 compiles it at tier 1 instead")
    void c2Bailout_fallsBackToTier1() throws Exception {
        List<CompilationLine> lines =
                CompilationLine.forMethod(runGenerated(1_000, List.of()).lines(), GENERATED_APPLY);

        assertThat(lines)
                .filteredOn(CompilationLine::compileSkipped)
                .singleElement()
                .satisfies(skipped -> assertThat(skipped.tier()).isEqualTo(4));
        assertThat(lines)
                .filteredOn(CompilationLine::installedCode)
                .extracting(CompilationLine::tier)
                .containsExactly(3, 4, 1);
    }

    private static ChildJvm.Result runGenerated(int steps, List<String> extraOptions) throws Exception {
        List<String> options = new ArrayList<>(extraOptions);
        options.addAll(
                List.of("-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + GENERATED_APPLY));
        ChildJvm.Result result = ChildJvm.run(HugeMethodProbe.class.getName(), options, List.of(String.valueOf(steps)));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result;
    }

    private static int bytecodeBytes(ChildJvm.Result result) {
        return result.lines().stream()
                .filter(line -> line.startsWith("bytecode bytes "))
                .map(line -> Integer.parseInt(line.substring("bytecode bytes ".length())))
                .findFirst()
                .orElseThrow();
    }
}
