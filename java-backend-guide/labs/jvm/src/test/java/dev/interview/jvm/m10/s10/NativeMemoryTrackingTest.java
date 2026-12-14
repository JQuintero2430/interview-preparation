package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// R6: Native Memory Tracking read with jcmd from a running child, before and after it grows memory outside the heap.
class NativeMemoryTrackingTest {

    private static final long GROWTH_KB = (long) NativeMemoryGrower.BLOCKS * NativeMemoryGrower.MIB / 1024;
    private static final Pattern GROWN = Pattern.compile("grown rss_kb_before=(-?\\d+) rss_kb_after=(-?\\d+)");
    private static final Pattern THREADS = Pattern.compile("\\(threads #\\d+ ([+-]\\d+)\\)");
    private static final Pattern STACK =
            Pattern.compile("\\(stack: reserved=\\d+KB ([+-]\\d+)KB, committed=\\d+KB ([+-]\\d+)KB");

    @Test
    @DisplayName("M10 §10 · NMT is off by default and jcmd says so")
    void offByDefault(@TempDir Path dir) throws Exception {
        try (var jvm = RunningJvm.start(NativeMemoryGrower.class, List.of("-Xmx32m"), dir)) {
            var result = JdkTool.jcmd(jvm.pid(), "VM.native_memory", "summary");

            assertThat(result.exitCode()).isZero();
            assertThat(result.lines()).contains("Native memory tracking is not enabled");
            assertThat(NmtReport.parse(result.lines()).enabled()).isFalse();
        }
    }

    @Test
    @DisplayName("M10 §10 · NMT summary lists the JVM's memory categories with reserved and committed sizes")
    void summaryCategories(@TempDir Path dir) throws Exception {
        try (var jvm = RunningJvm.start(NativeMemoryGrower.class, nmt("-Xms64m", "-Xmx64m"), dir)) {
            var report = NmtReport.parse(
                    JdkTool.jcmd(jvm.pid(), "VM.native_memory", "summary").lines());

            assertThat(report.categories())
                    .containsKeys(
                            "Java Heap",
                            "Class",
                            "Thread",
                            "Code",
                            "GC",
                            "Compiler",
                            "Internal",
                            "Other",
                            "Symbol",
                            "Native Memory Tracking",
                            "Arena Chunk",
                            "Metaspace");
            assertThat(report.category("Java Heap").orElseThrow().reservedKb()).isEqualTo(64 * 1024);
            assertThat(report.nonHeapCommittedKb())
                    .isPositive()
                    .isLessThan(report.total().committedKb());
            assertThat(report.total().reservedKb()).isGreaterThan(report.total().committedKb());
            // committed is not resident: pages count against the container only once they are touched
            Path status = Path.of("/proc/" + jvm.pid() + "/status");
            assumeTrue(Files.isReadable(status), "resident size is read from /proc (Linux)");
            assertThat(residentKb(status)).isLessThan(report.total().committedKb());
        }
    }

    @Test
    @DisplayName("M10 §10 · an NMT baseline and diff show direct-buffer growth under the Other category")
    void directBuffersUnderOther(@TempDir Path dir) throws Exception {
        try (var jvm = RunningJvm.start(NativeMemoryGrower.class, nmt("-Dm10.grow=direct", "-Xmx64m"), dir)) {
            var diff = baselineGrowDiff(jvm, dir);

            var other = diff.report().category("Other").orElseThrow();
            assertThat(other.committedDeltaKb()).isBetween(GROWTH_KB, GROWTH_KB + 1024);
            assertThat(diff.report().category("Java Heap").orElseThrow().committedDeltaKb())
                    .isZero();
            assumeTrue(diff.rssGrowthKb() >= 0, "resident size is read from /proc (Linux)");
            assertThat(diff.rssGrowthKb()).isGreaterThanOrEqualTo(GROWTH_KB * 9 / 10);
        }
    }

    @Test
    @DisplayName("M10 §10 · memory a native library mallocs is resident but invisible to NMT")
    void nativeMallocIsInvisible(@TempDir Path dir) throws Exception {
        assumeTrue(Files.isReadable(Path.of("/proc/self/status")), "resident size is read from /proc (Linux)");
        var options = nmt("-Dm10.grow=malloc", "-Xmx64m", "--enable-native-access=ALL-UNNAMED");
        try (var jvm = RunningJvm.start(NativeMemoryGrower.class, options, dir)) {
            var diff = baselineGrowDiff(jvm, dir);

            assertThat(diff.rssGrowthKb()).isGreaterThanOrEqualTo(GROWTH_KB * 9 / 10);
            assertThat(diff.report().total().committedDeltaKb()).isLessThan(GROWTH_KB / 2);
        }
    }

    @Test
    @DisplayName("M10 §10 · each new thread reserves a full stack but commits only the pages it touched")
    void threadStacksReservedNotCommitted(@TempDir Path dir) throws Exception {
        try (var jvm = RunningJvm.start(NativeMemoryGrower.class, nmt("-Dm10.grow=threads", "-Xmx64m"), dir)) {
            List<String> diff = baselineGrowDiff(jvm, dir).lines();

            assertThat(firstDelta(diff, THREADS, 1)).isEqualTo(NativeMemoryGrower.THREADS);
            long stackReservedKb = firstDelta(diff, STACK, 1);
            long stackCommittedKb = firstDelta(diff, STACK, 2);
            assertThat(stackReservedKb).isGreaterThanOrEqualTo(NativeMemoryGrower.THREADS * 1024L);
            assertThat(stackCommittedKb).isLessThan(stackReservedKb / 4);
        }
    }

    private record Diff(List<String> lines, NmtReport report, long rssGrowthKb) {}

    private static Diff baselineGrowDiff(RunningJvm jvm, Path dir) throws Exception {
        assertThat(JdkTool.jcmd(jvm.pid(), "VM.native_memory", "baseline").lines())
                .contains("Baseline taken");
        Files.createFile(dir.resolve("grow"));
        Matcher grown = awaitGrown(jvm);
        List<String> lines =
                JdkTool.jcmd(jvm.pid(), "VM.native_memory", "summary.diff").lines();
        long before = Long.parseLong(grown.group(1));
        long after = Long.parseLong(grown.group(2));
        return new Diff(lines, NmtReport.parse(lines), before < 0 ? -1 : after - before);
    }

    private static Matcher awaitGrown(RunningJvm jvm) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            var match = jvm.output().stream()
                    .map(GROWN::matcher)
                    .filter(Matcher::matches)
                    .findFirst();
            if (match.isPresent()) {
                return match.get();
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new AssertionError("child never grew: " + jvm.output());
    }

    private static long firstDelta(List<String> lines, Pattern pattern, int group) {
        return lines.stream()
                .map(pattern::matcher)
                .filter(Matcher::find)
                .findFirst()
                .map(matcher -> Long.parseLong(matcher.group(group)))
                .orElseThrow(() -> new AssertionError("no " + pattern + " in " + lines));
    }

    private static long residentKb(Path status) throws Exception {
        return Files.readAllLines(status).stream()
                .filter(line -> line.startsWith("VmRSS:"))
                .mapToLong(line -> Long.parseLong(line.replaceAll("\\D", "")))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> nmt(String... options) {
        List<String> all = new ArrayList<>(List.of("-XX:NativeMemoryTracking=summary"));
        all.addAll(List.of(options));
        return all;
    }
}
