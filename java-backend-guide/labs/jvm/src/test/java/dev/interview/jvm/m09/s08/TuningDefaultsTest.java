package dev.interview.jvm.m09.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The goal flags each collector starts with, and what -XX:+AlwaysPreTouch costs in resident memory.
class TuningDefaultsTest {

    private static final long KB_PER_MB = 1024;

    @Test
    @DisplayName("M09 §8 · G1 starts with a 200 ms pause goal and GCTimeRatio 12; Parallel with GCTimeRatio 99")
    void goalDefaults_perCollector() throws Exception {
        var g1 = PrintedFlags.of(List.of("-XX:+UseG1GC"));
        var parallel = PrintedFlags.of(List.of("-XX:+UseParallelGC"));

        assertThat(g1.get("MaxGCPauseMillis").value()).isEqualTo("200");
        assertThat(g1.get("GCTimeRatio").value()).isEqualTo("12");
        assertThat(parallel.get("GCTimeRatio").value()).isEqualTo("99");
    }

    @Test
    @DisplayName("M09 §8 · AlwaysPreTouch is off by default; with it, the whole -Xms heap is resident at start-up")
    void alwaysPreTouch_makesTheHeapResidentAtStartup() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Linux"), "reads /proc/self/status");
        List<String> heap = List.of("-XX:+UseG1GC", "-Xms256m", "-Xmx256m");

        long lazy = residentKb(heap);
        long preTouched = residentKb(concat(heap, "-XX:+AlwaysPreTouch"));

        assertThat(PrintedFlags.of(List.of()).get("AlwaysPreTouch").value()).isEqualTo("false");
        assertThat(lazy).isLessThan(128 * KB_PER_MB);
        assertThat(preTouched).isGreaterThanOrEqualTo(256 * KB_PER_MB);
    }

    private static long residentKb(List<String> options) throws Exception {
        var result = ChildJvm.run(ResidentMemoryProbe.class.getName(), options, List.of());
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        String line = result.lines().stream()
                .filter(l -> l.startsWith("rss_kb="))
                .findFirst()
                .orElseThrow();
        return Long.parseLong(line.substring("rss_kb=".length()));
    }

    private static List<String> concat(List<String> options, String extra) {
        var all = new java.util.ArrayList<>(options);
        all.add(extra);
        return all;
    }
}
