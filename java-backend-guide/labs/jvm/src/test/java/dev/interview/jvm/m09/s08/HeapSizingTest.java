package dev.interview.jvm.m09.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// The heap a JDK 25 JVM gives itself, read from -XX:+PrintFlagsFinal in child JVMs. The container is not
// resized: -XX:MaxRAM stands in for the memory limit a cgroup would impose (the java man page defines both as
// "the maximum amount of available memory to the JVM process").
class HeapSizingTest {

    private static final long MB = 1024 * 1024;
    // HotSpot rounds the computed size up to its heap alignment (a region or a large page, at most a few MB).
    private static final long ALIGNMENT_SLACK = 4 * MB;

    private static Map<String, PrintedFlags.Flag> flags(String... options) throws Exception {
        return PrintedFlags.of(List.of(options));
    }

    private static long bytes(Map<String, PrintedFlags.Flag> flags, String name) {
        return Long.parseLong(flags.get(name).value());
    }

    @Test
    @DisplayName("M09 §8 · the default maximum heap is a quarter of the memory the JVM sees")
    void defaultMaxHeap_isAQuarterOfMemory() throws Exception {
        var quarter = flags("-XX:+UseG1GC", "-XX:MaxRAM=2g");
        var threeQuarters = flags("-XX:+UseG1GC", "-XX:MaxRAM=2g", "-XX:MaxRAMPercentage=75");

        assertThat(bytes(quarter, "MaxHeapSize")).isBetween(512 * MB, 512 * MB + ALIGNMENT_SLACK);
        assertThat(quarter.get("MaxHeapSize").origin()).isEqualTo("ergonomic");
        assertThat(bytes(threeQuarters, "MaxHeapSize")).isBetween(1536 * MB, 1536 * MB + ALIGNMENT_SLACK);
    }

    @Test
    @DisplayName("M09 §8 · with little memory the JVM takes half of it (MinRAMPercentage), then a ~125 MB floor")
    void smallMemory_usesMinRamPercentageThenTheFloor() throws Exception {
        var twoHundred = flags("-XX:+UseG1GC", "-XX:MaxRAM=200m");
        var threeHundred = flags("-XX:+UseG1GC", "-XX:MaxRAM=300m");

        assertThat(bytes(twoHundred, "MaxHeapSize")).isBetween(100 * MB, 100 * MB + ALIGNMENT_SLACK);
        assertThat(bytes(threeHundred, "MaxHeapSize")).isBetween(125 * MB, 125 * MB + ALIGNMENT_SLACK);
    }

    @ParameterizedTest(name = "MaxRAM={0}m")
    @ValueSource(longs = {200, 300, 400, 1024, 2048, 8192})
    @DisplayName("M09 §8 · HeapErgonomics predicts the JVM's default maximum and initial heap")
    void model_matchesTheJvm(long maxRamMb) throws Exception {
        var printed = flags("-XX:+UseG1GC", "-XX:MaxRAM=" + maxRamMb + "m");
        long maxHeap = HeapErgonomics.defaultMaxHeap(maxRamMb * MB);
        long initialHeap = HeapErgonomics.defaultInitialHeap(maxRamMb * MB);

        assertThat(bytes(printed, "MaxHeapSize")).isBetween(maxHeap, maxHeap + ALIGNMENT_SLACK);
        // The initial heap is never below MinHeapSize (8 MB in these runs), however little memory there is.
        long expectedInitial = Math.max(initialHeap, bytes(printed, "MinHeapSize"));
        assertThat(bytes(printed, "InitialHeapSize")).isBetween(expectedInitial, expectedInitial + ALIGNMENT_SLACK);
    }

    @Test
    @DisplayName("M09 §8 · -Xmx overrides MaxRAMPercentage")
    void xmx_overridesMaxRamPercentage() throws Exception {
        var printed = flags("-XX:+UseG1GC", "-XX:MaxRAM=2g", "-XX:MaxRAMPercentage=75", "-Xmx300m");

        assertThat(bytes(printed, "MaxHeapSize")).isEqualTo(300 * MB);
        assertThat(printed.get("MaxHeapSize").origin()).isEqualTo("command line");
    }

    @Test
    @DisplayName("M09 §8 · container support is on by default (Linux)")
    void containerSupport_isOnByDefault() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Linux"), "UseContainerSupport is a Linux-only flag");

        var printed = flags();

        assertThat(printed.get("UseContainerSupport").value()).isEqualTo("true");
        assertThat(printed.get("UseContainerSupport").origin()).isEqualTo("default");
    }
}
