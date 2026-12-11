package dev.interview.jvm.m10.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// What -XX:+PrintInlining shows for InliningProbe. CompileOnly limits compilation to caller() and copy(), so every
// decision printed is about their call sites. C1 and C2 both print decisions, with different wording: C2's
// "inline (hot)" and "hot method too big", C1's "inline" and "callee is too large" (HotSpot 25 bytecodeInfo.cpp and
// c1_GraphBuilder.cpp), which is how the tests tell the two compilers apart.
class InliningTest {

    private static final String PROBE = InliningProbe.class.getName();
    private static final int FREQ_INLINE_SIZE = 325;

    private static List<String> output;

    @BeforeAll
    static void runProbe() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                PROBE,
                List.of(
                        "-XX:+UnlockDiagnosticVMOptions",
                        "-XX:+PrintInlining",
                        "-XX:+PrintCompilation",
                        "-XX:CompileCommand=quiet",
                        "-XX:CompileOnly=" + PROBE + "::caller," + PROBE + "::copy"),
                List.of());
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        output = result.lines();
    }

    @Test
    @DisplayName("M10 §2 · C2 inlines a small callee on a hot call site")
    void c2InlinesASmallHotCallee() {
        assertThat(messagesFor("small")).contains("inline (hot)");
    }

    @Test
    @DisplayName("M10 §2 · C2 refuses a hot callee larger than FreqInlineSize (325 bytecode bytes)")
    void c2RefusesALargeHotCallee() {
        assertThat(InliningDecision.forCallee(output, PROBE + "::big")).anySatisfy(decision -> {
            assertThat(decision.message()).isEqualTo("failed to inline: hot method too big");
            assertThat(decision.bytes()).isGreaterThan(FREQ_INLINE_SIZE);
        });
    }

    @Test
    @DisplayName("M10 §2 · C1 inlines the small callee and refuses the large one as larger than C1MaxInlineSize")
    void c1UsesItsOwnSizeLimit() {
        assertThat(messagesFor("small")).contains("inline");
        assertThat(messagesFor("big")).contains("failed to inline: callee is too large");
    }

    @Test
    @DisplayName("M10 §2 · C2 replaces System.arraycopy with an intrinsic instead of a call")
    void c2UsesTheArraycopyIntrinsic() {
        assertThat(InliningDecision.forCallee(output, "java.lang.System::arraycopy"))
                .extracting(InliningDecision::message)
                .contains("(intrinsic)");
    }

    private static List<String> messagesFor(String method) {
        return InliningDecision.forCallee(output, PROBE + "::" + method).stream()
                .map(InliningDecision::message)
                .toList();
    }
}
