package dev.interview.jvm.m09.s05;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

// G1's region size: the model in G1Regions against what JDK 25 child JVMs report with -XX:+PrintFlagsFinal.
class G1RegionsTest {

    private static final long MB = 1024 * 1024;

    @ParameterizedTest(name = "-Xmx{0} → {1} MB regions")
    @CsvSource({"128m, 1", "2g, 1", "4g, 2", "8g, 4", "16g, 8", "64g, 32", "128g, 32"})
    @DisplayName("M09 §5 · G1's region size depends on the heap size")
    void ergonomicRegionSize_followsTheMaximumHeap(String maxHeap, long expectedMb) throws Exception {
        var flags = PrintedFlags.of(List.of("-XX:+UseG1GC", "-Xmx" + maxHeap));

        var regionSize = flags.get("G1HeapRegionSize");
        long maxHeapBytes = Long.parseLong(flags.get("MaxHeapSize").value());

        assertThat(Long.parseLong(regionSize.value())).isEqualTo(expectedMb * MB);
        assertThat(regionSize.origin()).isEqualTo("ergonomic");
        assertThat(G1Regions.ergonomicRegionSize(maxHeapBytes)).isEqualTo(expectedMb * MB);
    }

    @ParameterizedTest(name = "-XX:G1HeapRegionSize={0} → {1} bytes")
    @CsvSource({"512k, 1048576", "3m, 4194304", "64m, 67108864"})
    @DisplayName("M09 §5 · a requested region size is rounded up to a power of two, at least 1 MB")
    void requestedRegionSize_isRoundedUp(String requested, long expectedBytes) throws Exception {
        var flags = PrintedFlags.of(List.of("-XX:+UseG1GC", "-Xmx256m", "-XX:G1HeapRegionSize=" + requested));

        assertThat(Long.parseLong(flags.get("G1HeapRegionSize").value())).isEqualTo(expectedBytes);
        assertThat(G1Regions.requestedRegionSize(parseSize(requested))).isEqualTo(expectedBytes);
    }

    @Test
    @DisplayName("M09 §5 · a region size above 512 MB stops the JVM")
    void regionSizeAbove512Mb_isRejected() throws Exception {
        var result = ChildJvm.run(
                RegionSizeProbe.class.getName(), List.of("-XX:+UseG1GC", "-XX:G1HeapRegionSize=1g"), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines()).anySatisfy(line -> assertThat(line).contains("outside the allowed range"));
    }

    @Test
    @DisplayName("M09 §5 · a program reads its region size from HotSpotDiagnosticMXBean; 0 when G1 does not run")
    void currentRegionSize_readsTheRunningJvm() throws Exception {
        var g1 = ChildJvm.run(
                RegionSizeProbe.class.getName(), List.of("-XX:+UseG1GC", "-XX:G1HeapRegionSize=4m"), List.of());
        var serial = ChildJvm.run(RegionSizeProbe.class.getName(), List.of("-XX:+UseSerialGC"), List.of());

        assertThat(g1.lines()).contains("region=4194304");
        assertThat(serial.lines()).contains("region=0");
    }

    @Test
    @DisplayName("M09 §5 · humongous means more than half a region and takes whole regions")
    void humongousArithmetic() {
        long region = MB;

        assertThat(G1Regions.isHumongous(region / 2, region)).isFalse();
        assertThat(G1Regions.isHumongous(region / 2 + 8, region)).isTrue();
        assertThat(G1Regions.regionsFor(600 * 1024, region)).isEqualTo(1);
        assertThat(G1Regions.wastedBytes(600 * 1024, region)).isEqualTo(424 * 1024);
        assertThat(G1Regions.regionsFor(region + 16, region)).isEqualTo(2);
        assertThat(G1Regions.wastedBytes(region + 16, region)).isEqualTo(region - 16);
    }

    private static long parseSize(String size) {
        long value = Long.parseLong(size.substring(0, size.length() - 1));
        return size.endsWith("k") ? value * 1024 : value * MB;
    }
}
