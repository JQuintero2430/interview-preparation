package dev.interview.jvm.m10.s02;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Sample lines copied from JDK 25.0.5.1 -Xlog:deoptimization=debug output (format of HotSpot 25 log_deopt).
class UncommonTrapTest {

    private static final String BRANCH = "[0.038s][debug][deoptimization] cid=   4     level=4 Probe.classify(I)I"
            + " trap_bci=1 unstable_if reinterpret pc=0x00007fe6f7ec8740 relative_pc=0x0000000000000040";
    private static final String OSR = "[0.242s][debug][deoptimization] cid=   4 osr level=4"
            + " Probe.total([LProbe$Shape;)D trap_bci=27 osr_bci=11 class_check maybe_recompile"
            + " pc=0x00007fe32fec89c4 relative_pc=0x00000000000002a4";

    @Test
    @DisplayName("M10 §2 · a deoptimization log line gives the compiled code, the method, the bytecode, the reason and"
            + " the action")
    void parsesATrap() {
        var trap = UncommonTrap.parse(BRANCH).orElseThrow();

        assertThat(trap.compileId()).isEqualTo(4);
        assertThat(trap.osr()).isFalse();
        assertThat(trap.level()).isEqualTo(4);
        assertThat(trap.method()).isEqualTo("Probe.classify(I)I");
        assertThat(trap.trapBci()).isEqualTo(1);
        assertThat(trap.reason()).isEqualTo("unstable_if");
        assertThat(trap.action()).isEqualTo("reinterpret");
    }

    @Test
    @DisplayName("M10 §2 · a trap in OSR code is marked as such")
    void parsesAnOsrTrap() {
        var trap = UncommonTrap.parse(OSR).orElseThrow();

        assertThat(trap.osr()).isTrue();
        assertThat(trap.reason()).isEqualTo("class_check");
        assertThat(trap.action()).isEqualTo("maybe_recompile");
    }

    @Test
    @DisplayName("M10 §2 · traps are filtered by method name, and other lines are ignored")
    void filtersByMethod() {
        List<String> lines = List.of(BRANCH, OSR, "result 42");

        assertThat(UncommonTrap.inMethod(lines, "Probe.total"))
                .singleElement()
                .satisfies(trap -> assertThat(trap.trapBci()).isEqualTo(27));
    }
}
