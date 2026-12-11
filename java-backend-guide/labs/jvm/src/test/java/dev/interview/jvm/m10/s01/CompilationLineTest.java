package dev.interview.jvm.m10.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine.Attribute;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Sample lines copied from JDK 25.0.5.1 -XX:+PrintCompilation output (TieredProbe and the JDK's own methods).
class CompilationLineTest {

    @Test
    @DisplayName("M10 §1 · a PrintCompilation line gives the compile id, tier, method and size")
    void parsesAStandardCompilation() {
        var line = CompilationLine.parse("20    3       3       Probe::work (6 bytes)")
                .orElseThrow();

        assertThat(line.compileId()).isEqualTo(3);
        assertThat(line.tier()).isEqualTo(3);
        assertThat(line.method()).isEqualTo("Probe::work");
        assertThat(line.attributes()).isEmpty();
        assertThat(line.madeNotEntrant()).isFalse();
    }

    @Test
    @DisplayName("M10 §1 · an OSR line carries % and the bytecode index of the loop")
    void parsesAnOsrCompilation() {
        var line = CompilationLine.parse("23    5 %     4       Probe::loop @ 4 (26 bytes)")
                .orElseThrow();

        assertThat(line.isOsr()).isTrue();
        assertThat(line.osrBci()).isEqualTo(4);
        assertThat(line.tier()).isEqualTo(4);
    }

    @Test
    @DisplayName("M10 §1 · a retired version keeps its tier and carries the reason")
    void parsesMadeNotEntrant() {
        var line = CompilationLine.parse("20    3       3       Probe::work (6 bytes)   made not entrant: not used")
                .orElseThrow();

        assertThat(line.madeNotEntrant()).isTrue();
        assertThat(line.message()).isEqualTo("made not entrant: not used");
    }

    @Test
    @DisplayName("M10 §1 · native wrappers, and lines without a tier (-Xint, -XX:-TieredCompilation), parse too")
    void parsesNativeAndUntieredLines() {
        var nativeWrapper = CompilationLine.parse(
                        "18    1     n 0       jdk.internal.vm.Continuation::enterSpecial (native)   (static)")
                .orElseThrow();
        var untiered = CompilationLine.parse("23    3             Probe::work (6 bytes)")
                .orElseThrow();

        assertThat(nativeWrapper.attributes()).containsExactly(Attribute.NATIVE);
        assertThat(nativeWrapper.tier()).isZero();
        assertThat(untiered.tier()).isEqualTo(CompilationLine.NO_TIER);
    }

    @Test
    @DisplayName("M10 §1 · other output is ignored and lines are kept per method in order")
    void filtersByMethod() {
        List<String> output = List.of(
                "20    3       3       Probe::work (6 bytes)",
                "result 42",
                "20    4       4       Probe::work (6 bytes)",
                "22    5       3       Probe::other (9 bytes)");

        assertThat(CompilationLine.forMethod(output, "Probe::work"))
                .extracting(CompilationLine::compileId)
                .containsExactly(3, 4);
    }

    @Test
    @DisplayName("M10 §1 · a COMPILE SKIPPED line is a failed attempt, not installed code")
    void parsesCompileSkipped() {
        var line = CompilationLine.parse("30   30       4       Generated::apply (7751 bytes)   COMPILE SKIPPED: "
                        + "Out of stack space, increase MaxLabelRootDepth (retry at different tier)")
                .orElseThrow();

        assertThat(line.compileSkipped()).isTrue();
        assertThat(line.installedCode()).isFalse();
        assertThat(line.tier()).isEqualTo(4);
    }
}
