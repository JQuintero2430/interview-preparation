package dev.interview.jvm.m08.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Child JVMs only print their final flags and exit: reserving a 32 GB heap is virtual memory, nothing is touched.
class CompressedPointerFlagsTest {

    @Test
    @DisplayName("M08 §2 · UseCompressedOops is on at -Xmx31g and off at -Xmx32g")
    void compressedOopsSwitchOffAt32g() throws Exception {
        assertThat(flag(List.of("-Xmx31g"), "UseCompressedOops")).isEqualTo("true");
        assertThat(flag(List.of("-Xmx32g"), "UseCompressedOops")).isEqualTo("false");
    }

    @Test
    @DisplayName("M08 §2 · with -XX:ObjectAlignmentInBytes=16 compressed oops stay on at -Xmx48g")
    void largerAlignmentRaisesTheLimit() throws Exception {
        assertThat(flag(List.of("-Xmx48g"), "UseCompressedOops")).isEqualTo("false");
        assertThat(flag(List.of("-Xmx48g", "-XX:ObjectAlignmentInBytes=16"), "UseCompressedOops"))
                .isEqualTo("true");
    }

    @Test
    @DisplayName("M08 §2 · -XX:-UseCompressedClassPointers prints a deprecation warning on JDK 25")
    void compressedClassPointersOptionIsDeprecated() throws Exception {
        ChildJvm.Result result = ChildJvm.run(
                PrintedFlags.NoOpMain.class.getName(), List.of("-XX:-UseCompressedClassPointers"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .anyMatch(line -> line.contains("Option UseCompressedClassPointers was deprecated in version 25.0"));
    }

    @Test
    @DisplayName("M08 §2 · compact object headers are off by default, and switched off with a warning when"
            + " compressed class pointers are disabled")
    void compactHeadersNeedCompressedClassPointers() throws Exception {
        List<String> both = List.of("-XX:+UseCompactObjectHeaders", "-XX:-UseCompressedClassPointers");
        ChildJvm.Result result = ChildJvm.run(PrintedFlags.NoOpMain.class.getName(), both, List.of());

        assertThat(flag(List.of(), "UseCompactObjectHeaders")).isEqualTo("false");
        assertThat(flag(List.of("-XX:+UseCompactObjectHeaders"), "UseCompactObjectHeaders"))
                .isEqualTo("true");
        assertThat(flag(both, "UseCompactObjectHeaders")).isEqualTo("false");
        assertThat(result.lines())
                .anyMatch(line -> line.contains(
                        "Compact object headers require compressed class pointers. Disabling compact object headers."));
    }

    private static String flag(List<String> options, String name) throws Exception {
        return PrintedFlags.of(options).get(name).value();
    }
}
