package dev.interview.jvm.m09.ex1;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s05.CacheChurnWorkload;
import dev.interview.jvm.m09.s05.HumongousProbe;
import dev.interview.jvm.support.ChildJvm;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Ex09.1 criteria against real -Xlog:gc output of child JVMs with a fixed G1 heap. The workloads are M09 §5's:
// CacheChurnWorkload (a cache refreshed half at a time) and HumongousProbe (arrays dropped at once).
// The assertions are invariants of any run, never a pause count or a duration.
class GcLogSummaryRealLogTest {

    private static final Pattern PAUSE_LINE = Pattern.compile("Pause .* \\d+M->\\d+M\\(\\d+M\\) \\d+\\.\\d+ms$");

    private static List<String> gcLog(Class<?> main, List<String> heap, String... args) throws Exception {
        var options = new ArrayList<>(List.of("-XX:+UseG1GC", "-Xlog:gc"));
        options.addAll(heap);
        var result = ChildJvm.run(main.getName(), options, List.of(args));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines();
    }

    private static List<String> cacheChurn(String cacheMb) throws Exception {
        return gcLog(CacheChurnWorkload.class, List.of("-Xms128m", "-Xmx128m"), cacheMb);
    }

    @RepeatedTest(3)
    @DisplayName(
            "Ex09.1 · (4) on a real G1 log it reads every pause line, and no pause ends with more heap than it began")
    void realLogPausesMatchPlainCount() throws Exception {
        List<String> log = cacheChurn("40");

        var summary = GcLogSummary.parse(log.stream());

        long plainCount =
                log.stream().filter(line -> PAUSE_LINE.matcher(line).find()).count();
        assertThat(summary.collector()).contains("G1");
        assertThat(summary.pauseCount()).isPositive().isEqualTo(plainCount);
        assertThat(summary.pauses())
                .allSatisfy(pause -> assertThat(pause.afterMb()).isLessThanOrEqualTo(pause.beforeMb()));
        assertThat(summary.unrecognizedLines())
                .as("only the workload's own output line")
                .isEqualTo(1);
        assertThat(summary.allocationRateMbPerSecond()).isPositive();
        assertThat(summary.gcOverhead()).isBetween(0.0, 1.0);
    }

    @Test
    @DisplayName("Ex09.1 · (5) a real evacuation failure and the full GC after it are findings, in that order")
    void realEvacuationFailureThenFull() throws Exception {
        var findings = GcLogSummary.parse(cacheChurn("80").stream()).findings();

        var failure = findings.stream()
                .filter(f -> f.rule() == FindingRule.EVACUATION_FAILURE)
                .findFirst()
                .orElseThrow();
        var full = findings.stream()
                .filter(f -> f.rule() == FindingRule.FULL_COLLECTION)
                .findFirst()
                .orElseThrow();
        assertThat(failure.detail()).isEqualTo("Allocation");
        assertThat(full.detail()).isEqualTo("G1 Compaction Pause");
        assertThat(failure.gcId()).isLessThan(full.gcId());
    }

    @Test
    @DisplayName("Ex09.1 · (5) a real humongous allocation that starts a pause is a finding")
    void realHumongousAllocation() throws Exception {
        List<String> log = gcLog(
                HumongousProbe.class,
                List.of("-Xms64m", "-Xmx64m", "-XX:G1HeapRegionSize=1m"),
                "bytes",
                String.valueOf(600 * 1024),
                "500");

        assertThat(GcLogSummary.parse(log.stream()).findings())
                .anySatisfy(f -> assertThat(f.rule()).isEqualTo(FindingRule.HUMONGOUS_ALLOCATION));
    }
}
