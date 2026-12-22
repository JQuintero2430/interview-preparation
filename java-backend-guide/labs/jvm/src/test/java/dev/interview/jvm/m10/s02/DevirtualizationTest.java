package dev.interview.jvm.m10.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.s01.CompilationLine;
import dev.interview.testsupport.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// What C2 does with one interface call site, shape.area() in CallSiteProbe.total(), depending on how many receiver
// classes the type profile saw. Each mode runs in a fresh JVM, because the profile accumulates for the JVM's life.
class DevirtualizationTest {

    private static final String PROBE = CallSiteProbe.class.getName();
    private static final String TOTAL = PROBE + "::total";
    private static final String HOT_INLINE = "inline (hot)";

    @Test
    @DisplayName("M10 §2 · a monomorphic call site: C2 inlines the one receiver class's method")
    void monomorphic_inlinesTheOnlyReceiver() throws Exception {
        List<String> output = run("1");

        assertThat(messagesFor(output, "Circle")).contains(HOT_INLINE);
        assertThat(messagesFor(output, "Shape")).doesNotContain("failed to inline: virtual call");
    }

    @Test
    @DisplayName("M10 §2 · a bimorphic call site: C2 inlines both receiver classes' methods")
    void bimorphic_inlinesBothReceivers() throws Exception {
        List<String> output = run("2");

        assertThat(messagesFor(output, "Circle")).contains(HOT_INLINE);
        assertThat(messagesFor(output, "Square")).contains(HOT_INLINE);
    }

    @Test
    @DisplayName("M10 §2 · a megamorphic call site: three receiver classes in equal shares leave a virtual call")
    void megamorphic_keepsAVirtualCall() throws Exception {
        List<String> output = run("3");

        assertThat(messagesFor(output, "Shape")).contains("failed to inline: virtual call");
        for (String shape : List.of("Circle", "Square", "Triangle")) {
            assertThat(messagesFor(output, shape)).doesNotContain(HOT_INLINE);
        }
    }

    @Test
    @DisplayName("M10 §2 · a new receiver class at a monomorphic site hits the class check: uncommon trap, then"
            + " recompilation")
    void newReceiverClass_trapsAndRecompiles() throws Exception {
        List<String> output = run("switch", "-Xlog:deoptimization=debug");
        List<String> afterSwitch = output.subList(output.indexOf("three classes from now on"), output.size());

        List<String> evidence = afterSwitch.stream()
                .filter(line -> line.contains("::total") || line.contains(".total("))
                .toList();

        assertThat(UncommonTrap.inMethod(afterSwitch, PROBE + ".total"))
                .as("traps and compilations of total() after the switch: %s", evidence)
                .isNotEmpty()
                .allSatisfy(trap -> assertThat(trap.reason()).isEqualTo("class_check"));
        assertThat(CompilationLine.forMethod(afterSwitch, TOTAL))
                .as("traps and compilations of total() after the switch: %s", evidence)
                .anySatisfy(line -> assertThat(line.message()).isEqualTo("made not entrant: uncommon trap"))
                .anySatisfy(line -> {
                    assertThat(line.installedCode()).isTrue();
                    assertThat(line.tier()).isEqualTo(4);
                });
    }

    private static List<String> run(String mode, String... extraOptions) throws Exception {
        List<String> options = new ArrayList<>(List.of(extraOptions));
        options.addAll(List.of(
                "-XX:+UnlockDiagnosticVMOptions",
                "-XX:+PrintInlining",
                "-XX:+PrintCompilation",
                "-XX:CompileCommand=quiet",
                "-XX:CompileOnly=" + TOTAL));
        ChildJvm.Result result = ChildJvm.run(PROBE, options, List.of(mode));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result.lines();
    }

    private static List<String> messagesFor(List<String> output, String shape) {
        return InliningDecision.forCallee(output, PROBE + "$" + shape + "::area").stream()
                .map(InliningDecision::message)
                .toList();
    }
}
