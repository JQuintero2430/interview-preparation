package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Each case runs RestrictedCallProbe in a child JVM, so the native-access flags never touch the test JVM.
class NativeAccessTest {

    private static final String PROBE = RestrictedCallProbe.class.getName();

    @Test
    @DisplayName("M08 §8 · a restricted method warns without --enable-native-access, once per module")
    void restrictedMethod_warnsOncePerModule() throws Exception {
        var result = ChildJvm.run(PROBE, List.of(), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .filteredOn(line -> line.startsWith("WARNING:"))
                .hasSize(4)
                .first()
                .isEqualTo("WARNING: A restricted method in java.lang.foreign.Linker has been called");
        assertThat(result.lines())
                .contains(
                        "WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module",
                        "WARNING: Restricted methods will be blocked in a future release unless native access is enabled",
                        "two downcall handles created");
        assertThat(result.lines())
                .anyMatch(
                        line -> line.startsWith("WARNING: java.lang.foreign.Linker::downcallHandle has been called by "
                                + PROBE + " in an unnamed module"));
    }

    @Test
    @DisplayName("M08 §8 · System.loadLibrary is a restricted method too, and its warning names it")
    void loadLibrary_isRestricted() throws Exception {
        var result = ChildJvm.run(PROBE, List.of(), List.of("loadLibrary"));

        assertThat(result.lines())
                .startsWith("WARNING: A restricted method in java.lang.System has been called")
                .anyMatch(line -> line.startsWith("WARNING: java.lang.System::loadLibrary has been called by " + PROBE))
                .endsWith("UnsatisfiedLinkError");
    }

    @Test
    @DisplayName("M08 §8 · after one warning for a module, its next restricted calls are silent, JNI and FFM alike")
    void oneWarningPerModule_acrossApis() throws Exception {
        var result = ChildJvm.run(PROBE, List.of(), List.of("both"));

        assertThat(result.lines())
                .contains("WARNING: A restricted method in java.lang.foreign.Linker has been called")
                .doesNotContain("WARNING: A restricted method in java.lang.System has been called")
                .filteredOn(line -> line.startsWith("WARNING:"))
                .hasSize(4);
        assertThat(result.lines()).endsWith("two downcall handles created", "UnsatisfiedLinkError");
    }

    @Test
    @DisplayName("M08 §8 · --enable-native-access=ALL-UNNAMED removes the warning for class-path code")
    void enableNativeAccess_silencesWarning() throws Exception {
        var result = ChildJvm.run(PROBE, List.of("--enable-native-access=ALL-UNNAMED"), List.of("both"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).containsExactly("two downcall handles created", "UnsatisfiedLinkError");
    }

    @Test
    @DisplayName("M08 §8 · --illegal-native-access=deny turns the warning into IllegalCallerException")
    void deny_throwsIllegalCallerException() throws Exception {
        var result = ChildJvm.run(PROBE, List.of("--illegal-native-access=deny"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .anyMatch(line -> line.startsWith("Exception in thread \"main\" java.lang.IllegalCallerException: "
                        + "Illegal native access from an unnamed module"))
                .doesNotContain("two downcall handles created");
    }

    @Test
    @DisplayName("M08 §8 · enabling native access for another module only warns for the class path (JEP 472)")
    void enableForOtherModule_stillWarns() throws Exception {
        var result = ChildJvm.run(PROBE, List.of("--enable-native-access=java.base"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains(
                        "WARNING: A restricted method in java.lang.foreign.Linker has been called",
                        "two downcall handles created");
    }
}
