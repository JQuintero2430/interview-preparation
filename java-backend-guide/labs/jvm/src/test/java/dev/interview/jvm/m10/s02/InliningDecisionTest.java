package dev.interview.jvm.m10.s02;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Sample lines copied from JDK 25.0.5.1 -XX:+PrintInlining output (C1 and C2 decisions for the s02 probes).
class InliningDecisionTest {

    @Test
    @DisplayName("M10 §2 · a PrintInlining line gives the call's bytecode index, the callee, its size and the decision")
    void parsesAnInlinedCall() {
        var decision = InliningDecision.parse(
                        "                              @ 1   Probe::small (8 bytes)   inline (hot)")
                .getFirst();

        assertThat(decision.bci()).isEqualTo(1);
        assertThat(decision.callee()).isEqualTo("Probe::small");
        assertThat(decision.bytes()).isEqualTo(8);
        assertThat(decision.message()).isEqualTo("inline (hot)");
        assertThat(decision.inlined()).isTrue();
    }

    @Test
    @DisplayName("M10 §2 · a refused call is not inlined, and the reason is kept")
    void parsesARefusedCall() {
        var decision = InliningDecision.parse(
                        "                              @ 5   Probe::big (384 bytes)   failed to inline: hot method too big")
                .getFirst();

        assertThat(decision.inlined()).isFalse();
        assertThat(decision.message()).isEqualTo("failed to inline: hot method too big");
    }

    @Test
    @DisplayName("M10 §2 · a monomorphic site gives one decision; the type-profile note is not a decision")
    void dropsTheTypeProfileNote() {
        var decisions = InliningDecision.parse("                              @ 27   Probe$Circle::area (14 bytes)"
                + "   inline (hot)   callee changed to  Probe::total (42 bytes)"
                + "    \\-> TypeProfile (43396/43396 counts) = Probe$Circle");

        assertThat(decisions).singleElement().satisfies(decision -> {
            assertThat(decision.callee()).isEqualTo("Probe$Circle::area");
            assertThat(decision.message()).isEqualTo("inline (hot)");
        });
    }

    @Test
    @DisplayName("M10 §2 · a bimorphic site prints both receivers' decisions on one line")
    void parsesBothDecisionsOfABimorphicSite() {
        var decisions = InliningDecision.parse(
                "                              @ 27   Probe$Circle::area (14 bytes)"
                        + "   inline (hot)   callee changed to  Probe$Square::area (10 bytes)   inline (hot)"
                        + "   callee changed to  Probe::total (42 bytes)    \\-> TypeProfile (22972/45944 counts) = Probe$Square"
                        + "   callee changed to  Probe::total (42 bytes)    \\-> TypeProfile (22972/45944 counts) = Probe$Circle");

        assertThat(decisions)
                .extracting(InliningDecision::callee)
                .containsExactly("Probe$Circle::area", "Probe$Square::area");
        assertThat(decisions)
                .allSatisfy(decision -> assertThat(decision.inlined()).isTrue());
    }

    @Test
    @DisplayName("M10 §2 · an intrinsic is a successful decision with a size of 0 bytes")
    void parsesAnIntrinsic() {
        var decision = InliningDecision.parse(
                        "                              @ 6   java.lang.System::arraycopy (0 bytes)   (intrinsic)")
                .getFirst();

        assertThat(decision.inlined()).isTrue();
        assertThat(decision.intrinsic()).isTrue();
        assertThat(decision.bytes()).isZero();
    }

    @Test
    @DisplayName("M10 §2 · PrintCompilation lines and other output are not inlining decisions")
    void ignoresOtherLines() {
        List<String> lines = List.of(
                "28    3       3       Probe::caller (10 bytes)",
                "result 42",
                "                              @ 27   Probe$Shape::area (0 bytes)   failed to inline: virtual call");

        assertThat(InliningDecision.forCallee(lines, "Probe$Shape::area"))
                .singleElement()
                .satisfies(decision -> assertThat(decision.message()).isEqualTo("failed to inline: virtual call"));
    }
}
