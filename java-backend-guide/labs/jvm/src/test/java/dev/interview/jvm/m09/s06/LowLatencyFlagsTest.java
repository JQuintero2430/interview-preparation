package dev.interview.jvm.m09.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.support.ChildJvm;
import dev.interview.jvm.support.PrintedFlags;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LowLatencyFlagsTest {

    @Test
    @DisplayName("M09 §6 · ZGC does not use compressed oops; G1 and Shenandoah do at the same heap size")
    void compressedOops_offOnlyUnderZgc() throws Exception {
        var zgc = PrintedFlags.of(List.of("-XX:+UseZGC", "-Xmx1g"));
        var g1 = PrintedFlags.of(List.of("-XX:+UseG1GC", "-Xmx1g"));
        var shenandoah = PrintedFlags.of(List.of("-XX:+UseShenandoahGC", "-Xmx1g"));

        assertThat(zgc.get("UseCompressedOops").value()).isEqualTo("false");
        assertThat(zgc.get("UseCompressedOops").origin()).isEqualTo("ergonomic");
        assertThat(g1.get("UseCompressedOops").value()).isEqualTo("true");
        assertThat(shenandoah.get("UseCompressedOops").value()).isEqualTo("true");
    }

    @Test
    @DisplayName(
            "M09 §6 · ZGC's defaults: uncommit on after 300 s, no periodic cycle, SoftMaxHeapSize set ergonomically")
    void zgcDefaults() throws Exception {
        var flags = PrintedFlags.of(List.of("-XX:+UseZGC", "-Xmx1g"));

        assertThat(flags.get("ZUncommit").value()).isEqualTo("true");
        assertThat(flags.get("ZUncommitDelay").value()).isEqualTo("300");
        assertThat(flags.get("ZCollectionInterval").value()).startsWith("0.0");
        assertThat(flags.get("SoftMaxHeapSize").origin()).isEqualTo("ergonomic");
        assertThat(Long.parseLong(flags.get("SoftMaxHeapSize").value())).isEqualTo(1024L * 1024 * 1024);
    }

    @Test
    @DisplayName("M09 §6 · ZGC starts with an 8 MB heap")
    void zgcRunsInASmallHeap() throws Exception {
        var result = ChildJvm.run(
                LiveSetChurn.class.getName(), List.of("-XX:+UseZGC", "-Xmx8m", "-Xlog:gc"), List.of("1", "200"));

        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        assertThat(result.lines()).anyMatch(line -> line.contains("Collection ("));
    }

    @Test
    @DisplayName(
            "M09 §6 · Shenandoah's defaults: single-generation snapshot-at-the-beginning mode, adaptive heuristics")
    void shenandoahDefaults() throws Exception {
        var flags = PrintedFlags.of(List.of("-XX:+UseShenandoahGC", "-Xmx1g"));

        assertThat(flags.get("ShenandoahGCMode").value()).isEqualTo("satb");
        assertThat(flags.get("ShenandoahGCHeuristics").value()).isEqualTo("adaptive");
    }
}
