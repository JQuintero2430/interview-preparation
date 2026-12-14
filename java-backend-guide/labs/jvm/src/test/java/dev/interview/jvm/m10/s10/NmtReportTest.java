package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1: the parser on lines copied from a JDK 25 child's jcmd output (2026-12-14), trimmed to a few categories.
class NmtReportTest {

    private static final List<String> SUMMARY = List.of(
            "983:",
            "",
            "Native Memory Tracking:",
            "",
            "Total: reserved=1508050KB, committed=134454KB",
            "       malloc: 11790KB #6733, peak=11671KB #6735",
            "-                 Java Heap (reserved=65536KB, committed=65536KB)",
            "                            (mmap: reserved=65536KB, committed=65536KB, at peak)",
            "-                    Thread (reserved=18491KB, committed=903KB)",
            "                            (threads #18)",
            "-        Shared class space (reserved=16384KB, committed=13928KB, readonly=0KB)");

    private static final List<String> DIFF = List.of(
            "Total: reserved=1573741KB +65690KB, committed=200149KB +65694KB",
            "-                 Java Heap (reserved=65536KB, committed=65536KB)",
            "-                     Other (reserved=65546KB +65536KB, committed=65546KB +65536KB)",
            "-    Native Memory Tracking (reserved=130KB +5KB, committed=130KB +5KB)");

    @Test
    @DisplayName("M10 §10 · NmtReport reads the total and each category of a summary")
    void summary() {
        var report = NmtReport.parse(SUMMARY);

        assertThat(report.enabled()).isTrue();
        assertThat(report.total()).isEqualTo(new NmtReport.Amount(1508050, 0, 134454, 0));
        assertThat(report.categories()).containsOnlyKeys("Java Heap", "Thread", "Shared class space");
        assertThat(report.category("Shared class space").orElseThrow().committedKb())
                .isEqualTo(13928);
        assertThat(report.nonHeapCommittedKb()).isEqualTo(134454 - 65536);
    }

    @Test
    @DisplayName("M10 §10 · NmtReport reads the change since the baseline from a summary.diff")
    void diff() {
        var report = NmtReport.parse(DIFF);

        assertThat(report.total().committedDeltaKb()).isEqualTo(65694);
        assertThat(report.category("Other").orElseThrow()).isEqualTo(new NmtReport.Amount(65546, 65536, 65546, 65536));
        assertThat(report.category("Java Heap").orElseThrow().committedDeltaKb())
                .isZero();
        assertThat(report.category("Native Memory Tracking")).isPresent();
    }

    @Test
    @DisplayName("M10 §10 · NmtReport marks a JVM without NMT as disabled and rejects text with no total")
    void disabledAndInvalid() {
        assertThat(NmtReport.parse(List.of("1239:", "Native memory tracking is not enabled"))
                        .enabled())
                .isFalse();
        assertThatThrownBy(() -> NmtReport.parse(List.of("no such output")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
