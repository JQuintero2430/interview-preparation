package dev.interview.jvm.m09.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.OperatingSystemMXBean;
import dev.interview.jvm.m09.s05.CacheChurnWorkload;
import dev.interview.jvm.m09.s09.SafepointLogLine;
import dev.interview.jvm.m09.support.GcLogLines;
import dev.interview.jvm.m09.support.GcLogLines.Pause;
import dev.interview.jvm.support.ChildJvm;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Question-bank claims of M09 (QB-M09-01 onwards). Collection depends on the collector and on start-up flags, so
// each check runs its program in a child JVM with a small fixed heap and an explicit collector.
class Q09OutputsTest {

    private static final List<String> SMALL_HEAP = List.of("-Xms64m", "-Xmx64m");
    private static final Pattern CYCLE_START = Pattern.compile("GC\\((\\d+)\\) Concurrent Mark Cycle$");
    private static final long SERVER_CLASS_MEMORY = 1792L * 1024 * 1024;
    private static final Pattern HEAP_USED = Pattern.compile("heap used: (\\d+) MB");
    private static final Pattern TRAFFIC = Pattern.compile("young=(\\d+) full=(\\d+) young ms=(\\d+) full ms=(\\d+)");
    private static final List<String> FIXED_YOUNG_128M = List.of("-XX:+UseSerialGC", "-Xms128m", "-Xmx128m", "-Xmn32m");
    private static final long MS = 1_000_000L;

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseZGC", "-XX:+UseShenandoahGC"})
    @DisplayName(
            "Q09.03 · the cycle and the captured local are collected; the screen and the cache entry stay reachable")
    void q09_03(String collector) throws Exception {
        var result = ChildJvm.run(Q09_03.class.getName(), with(collector), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "cycle: collected", "screen: reachable", "cache entry: reachable", "captured local: collected");
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseG1GC"})
    @DisplayName("Q09.03 · with -XX:+DisableExplicitGC the retained two stay reachable and the other two may be either")
    void q09_03_withoutExplicitGc(String collector) throws Exception {
        var result = ChildJvm.run(Q09_03.class.getName(), with(collector, "-XX:+DisableExplicitGC"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(4);
        assertThat(result.lines().get(0)).isIn("cycle: collected", "cycle: reachable");
        assertThat(result.lines().get(1)).isEqualTo("screen: reachable");
        assertThat(result.lines().get(2)).isEqualTo("cache entry: reachable");
        assertThat(result.lines().get(3)).isIn("captured local: collected", "captured local: reachable");
    }

    @Test
    @DisplayName("Q09.09 · card-based collectors use 512-byte cards by default; ZGC has no card table")
    void q09_09_cardSize() throws Exception {
        for (String collector :
                List.of("-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC", "-XX:+UseShenandoahGC")) {
            var result = ChildJvm.run(Q09_10.class.getName(), List.of(collector, "-Xlog:gc+init"), List.of());
            assertThat(result.lines())
                    .as(collector)
                    .anySatisfy(line -> assertThat(line).endsWith("CardTable entry size: 512"));
        }
        var zgc = ChildJvm.run(Q09_10.class.getName(), List.of("-XX:+UseZGC", "-Xlog:gc+init"), List.of());
        assertThat(zgc.lines()).noneSatisfy(line -> assertThat(line).contains("CardTable"));
    }

    @Test
    @DisplayName("Q09.09 · GCCardSizeInBytes changes the card size within 128 to 1024 bytes")
    void q09_09_cardSizeFlag() throws Exception {
        var larger = ChildJvm.run(
                Q09_10.class.getName(),
                List.of("-XX:+UseG1GC", "-XX:GCCardSizeInBytes=1024", "-Xlog:gc+init"),
                List.of());
        var tooLarge =
                ChildJvm.run(Q09_10.class.getName(), List.of("-XX:+UseG1GC", "-XX:GCCardSizeInBytes=2048"), List.of());

        assertThat(larger.lines()).anySatisfy(line -> assertThat(line).endsWith("CardTable entry size: 1024"));
        assertThat(tooLarge.exitCode()).isNotZero();
        assertThat(tooLarge.lines())
                .contains("uint GCCardSizeInBytes=2048 is outside the allowed range [ 128 ... 1024 ]");
    }

    @Test
    @DisplayName("Q09.10 · one CPU runs Serial, four run G1, ZGenerational is ignored, the CMS flag stops the JVM")
    void q09_10() throws Exception {
        long physical =
                ManagementFactory.getPlatformMXBean(OperatingSystemMXBean.class).getTotalMemorySize();
        assumeTrue(physical >= SERVER_CLASS_MEMORY, "the four-CPU run needs a machine with at least 1792 MB");

        var one = q09_10Run("-XX:ActiveProcessorCount=1");
        var four = q09_10Run("-XX:ActiveProcessorCount=4");
        var zgc = q09_10Run("-XX:ActiveProcessorCount=4", "-XX:+UseZGC", "-XX:-ZGenerational");
        var cms = q09_10Run("-XX:ActiveProcessorCount=4", "-XX:+UseConcMarkSweepGC");

        assertThat(one.exitCode()).isZero();
        assertThat(one.lines()).containsExactly("processors: 1", "collector: SERIAL");
        assertThat(four.exitCode()).isZero();
        assertThat(four.lines()).containsExactly("processors: 4", "collector: G1");
        assertThat(zgc.exitCode()).isZero();
        assertThat(zgc.lines())
                .containsExactly(
                        "OpenJDK 64-Bit Server VM warning: Ignoring option ZGenerational; support was removed in 24.0",
                        "processors: 4",
                        "collector: ZGC");
        assertThat(cms.exitCode()).isEqualTo(1);
        assertThat(cms.lines())
                .containsExactly(
                        "Unrecognized VM option 'UseConcMarkSweepGC'",
                        "Error: Could not create the Java Virtual Machine.",
                        "Error: A fatal exception has occurred. Program will exit.");
    }

    private static ChildJvm.Result q09_10Run(String... options) throws Exception {
        return ChildJvm.run(Q09_10.class.getName(), List.of(options), List.of());
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {
                "-XX:+UseParNewGC",
                "-XX:CMSInitiatingOccupancyFraction=70",
                "-XX:+UseCMSInitiatingOccupancyOnly",
                "-XX:+CMSParallelRemarkEnabled",
                "-XX:+CMSClassUnloadingEnabled"
            })
    @DisplayName("Q09.12 · CMS-era tuning flags are unrecognized in JDK 25, so the JVM does not start")
    void q09_12_cmsTuningFlags(String option) throws Exception {
        var result = ChildJvm.run(Q09_10.class.getName(), List.of("-XX:+UseG1GC", option), List.of());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.lines())
                .first()
                .satisfies(line -> assertThat(line)
                        .startsWith("Unrecognized VM option '" + option.replaceFirst("^-XX:[+-]?", "")));
    }

    @Test
    @DisplayName("Q09.15 · Remark and Cleanup carry their concurrent cycle's GC id; the cycle line is not a pause")
    void q09_15_readingAG1Log() throws Exception {
        var result = ChildJvm.run(
                CacheChurnWorkload.class.getName(),
                List.of("-XX:+UseG1GC", "-Xms128m", "-Xmx128m", "-Xlog:gc"),
                List.of("40"));
        assertThat(result.exitCode()).isZero();
        List<Pause> pauses = result.lines().stream()
                .map(GcLogLines::parse)
                .flatMap(Optional::stream)
                .toList();

        assertThat(result.lines())
                .filteredOn(line -> line.contains("Concurrent Mark Cycle"))
                .isNotEmpty()
                .allSatisfy(line -> assertThat(GcLogLines.parse(line)).isEmpty()); // concurrent, not a pause
        assertThat(pauses).allSatisfy(pause -> assertThat(pause.capacityMb()).isEqualTo(128));
        assertThat(pauses)
                .filteredOn(pause -> pause.title().startsWith("Pause Young"))
                .allSatisfy(pause -> assertThat(pause.afterMb()).isLessThanOrEqualTo(pause.beforeMb()));
        // Each Remark and Cleanup carries the id of the concurrent cycle that the line before the cycle started.
        int cycleId = -1;
        for (String line : result.lines()) {
            var cycleStart = CYCLE_START.matcher(line);
            if (cycleStart.find()) {
                cycleId = Integer.parseInt(cycleStart.group(1));
            }
            var pause = GcLogLines.parse(line);
            if (pause.isPresent() && pause.get().title().matches("Pause (Remark|Cleanup)")) {
                assertThat(pause.get().gcId()).as(line).isEqualTo(cycleId);
            }
        }
        assertThat(pauses).anySatisfy(pause -> assertThat(pause.title()).startsWith("Pause Remark"));
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"-XX:+UseSerialGC", "-XX:+UseParallelGC", "-XX:+UseG1GC"})
    @DisplayName("Q09.22 · after a collection the soft cache still holds all 300 thumbnails, each requested once;"
            + " the bounded cache holds 32")
    void q09_22_softCacheKeepsEverything(String collector) throws Exception {
        var soft = ChildJvm.run(Q09_22.class.getName(), List.of(collector, "-Xms128m", "-Xmx128m"), List.of("soft"));
        var bounded =
                ChildJvm.run(Q09_22.class.getName(), List.of(collector, "-Xms128m", "-Xmx128m"), List.of("bounded"));

        assertThat(soft.lines()).singleElement().asString().startsWith("entries: 300, thumbnails held: 300, ");
        assertThat(heapUsedMb(soft.lines().get(0))).isGreaterThanOrEqualTo(75); // 300 x 256 KiB
        assertThat(bounded.lines()).singleElement().asString().startsWith("entries: 32, thumbnails held: 32, ");
        assertThat(heapUsedMb(bounded.lines().get(0))).isLessThan(20);
    }

    @Test
    @DisplayName("Q09.22 · under pressure G1 runs a full GC that keeps every soft thumbnail, then one that clears them"
            + " all; the map keeps its 300 entries")
    void q09_22_softCacheClearedAllAtOnce() throws Exception {
        var result = ChildJvm.run(
                Q09_22.class.getName(),
                List.of("-XX:+UseG1GC", "-Xms128m", "-Xmx128m", "-Xlog:gc"),
                List.of("soft", "pressure"));
        assertThat(result.exitCode()).isZero();
        List<String> reports = result.lines().stream()
                .filter(line -> line.startsWith("entries: "))
                .toList();
        List<Pause> fullPauses = GcLogLines.pauses(result.lines()).stream()
                .filter(pause -> pause.title().startsWith("Pause Full"))
                .toList();

        assertThat(reports).hasSize(2);
        assertThat(reports.get(0)).startsWith("entries: 300, thumbnails held: 300, ");
        assertThat(reports.get(1)).startsWith("entries: 300, thumbnails held: 0, ");
        assertThat(fullPauses).hasSizeGreaterThanOrEqualTo(2);
        Pause keptAll = fullPauses.get(fullPauses.size() - 2);
        Pause clearedAll = fullPauses.get(fullPauses.size() - 1);
        assertThat(keptAll.afterMb()).isGreaterThanOrEqualTo(75);
        assertThat(clearedAll.afterMb()).isLessThan(10);
    }

    @Test
    @DisplayName("Q09.24 · the same traffic in a four times larger heap runs a fifth of the young collections and no"
            + " full collection")
    void q09_24_largerHeapCollectsLessOften() throws Exception {
        Traffic small = traffic(FIXED_YOUNG_128M, 1000, 40_000);
        Traffic large = traffic(List.of("-XX:+UseSerialGC", "-Xms512m", "-Xmx512m"), 1000, 40_000);

        assertThat(small.full()).isPositive();
        assertThat(large.full()).isZero();
        assertThat(large.young() * 3).isLessThan(small.young());
    }

    @Test
    @DisplayName("Q09.24 · with promoted garbage piling up, a 1 GB heap runs far fewer full collections than a 128 MB"
            + " heap, and each one takes longer")
    void q09_24_largerHeapLongerFullCollections() throws Exception {
        Traffic small = traffic(FIXED_YOUNG_128M, 3000, 400_000);
        Traffic large = traffic(List.of("-XX:+UseSerialGC", "-Xms1g", "-Xmx1g", "-Xmn32m"), 3000, 400_000);

        assertThat(large.full()).isPositive();
        assertThat(large.full() * 5).isLessThan(small.full());
        assertThat(large.fullMillis() / large.full()).isGreaterThan(small.fullMillis() / small.full());
    }

    @Test
    @DisplayName("Q09.26 · ten times the requests in flight overflows the survivors: tenuring threshold 1, longer young"
            + " pauses and full collections; one tenth keeps threshold 15 and no full collection")
    void q09_26_requestsInFlightOverflowSurvivors() throws Exception {
        var options = new ArrayList<>(FIXED_YOUNG_128M);
        options.add("-Xlog:gc+age=debug");
        var normal = ChildJvm.run(Q09_26.class.getName(), options, List.of("100", "40000"));
        var peak = ChildJvm.run(Q09_26.class.getName(), options, List.of("1000", "40000"));
        Traffic normalTraffic = Traffic.of(normal.lines());
        Traffic peakTraffic = Traffic.of(peak.lines());

        assertThat(normal.lines())
                .filteredOn(line -> line.contains("new threshold"))
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line).contains("new threshold 15 "));
        assertThat(peak.lines())
                .filteredOn(line -> line.contains("new threshold"))
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line).contains("new threshold 1 "));
        assertThat(normalTraffic.full()).isZero();
        assertThat(peakTraffic.full()).isPositive();
        assertThat(peakTraffic.youngMillis()).isGreaterThan(normalTraffic.youngMillis() * 3);
    }

    @Test
    @DisplayName("Q09.28 · with -XX:-UseCountedLoopSafepoints the risk job holds G1's safepoint for hundreds of"
            + " milliseconds while the pause itself is short; without the flag it does not")
    void q09_28_riskLoopDelaysTheSafepoint() throws Exception {
        var withFlag = riskService("-XX:-UseCountedLoopSafepoints");
        var withoutFlag = riskService();
        SafepointLogLine late = gcSafepoint(withFlag);
        SafepointLogLine prompt = gcSafepoint(withoutFlag);
        Pause pause = GcLogLines.pauses(withFlag.lines()).getFirst();
        String seen = "with the flag: " + late + ", " + pause + "; without: " + prompt;

        assertThat(late.reachingNanos()).as(seen).isGreaterThan(300 * MS);
        assertThat(late.reachingShare()).as(seen).isGreaterThan(0.9);
        assertThat(late.runnableThreads()).as(seen).isEqualTo(1);
        assertThat(pause.millis() * MS * 10).as(seen).isLessThan(late.totalNanos());
        assertThat(prompt.reachingNanos() * 10).as(seen).isLessThan(late.reachingNanos());
    }

    @Test
    @DisplayName("Q09.28 · the risk job waits for C2: tier-4 code in use and no C1 code still in use")
    void q09_28_waitsUntilOnlyC2CodeIsInUse() {
        String method = "dev.interview.jvm.m09.outputs.Q09_28.lossProbability(IJ)D";
        String c1 = "11 3 0 " + method + " [0x1, 0x2 - 0x3]";
        String c1Retired = "11 3 1 " + method + " [0x1, 0x2 - 0x3]";
        String c2 = "14 4 0 " + method + " [0x4, 0x5 - 0x6]";
        String other = "15 4 0 java.lang.String.hashCode()I [0x7, 0x8 - 0x9]";

        assertThat(Q09_28.onlyC2CodeInUse(other)).isFalse();
        assertThat(Q09_28.onlyC2CodeInUse(c1)).isFalse();
        assertThat(Q09_28.onlyC2CodeInUse(c1 + "\n" + c2)).isFalse();
        assertThat(Q09_28.onlyC2CodeInUse(c1Retired + "\n" + c2 + "\n" + other)).isTrue();
    }

    @Test
    @DisplayName("Q09.28 · SafepointTimeout names the risk job; the sleeping and waiting threads are already safe")
    void q09_28_safepointTimeoutNamesTheRiskJob() throws Exception {
        var result =
                riskService("-XX:-UseCountedLoopSafepoints", "-XX:+SafepointTimeout", "-XX:SafepointTimeoutDelay=200");

        assertThat(result.lines())
                .as(String.join("\n", result.lines()))
                .anySatisfy(line -> assertThat(line).contains("[warning][safepoint] # \"risk-job\""))
                .noneSatisfy(line -> assertThat(line).contains("\"cache-refresher\""))
                .noneSatisfy(line -> assertThat(line).contains("\"audit-writer\""));
    }

    private static ChildJvm.Result riskService(String... flags) throws Exception {
        var options = new ArrayList<>(List.of("-XX:+UseG1GC", "-Xmx64m", "-Xlog:gc,safepoint"));
        options.addAll(List.of(flags));
        var result = ChildJvm.run(Q09_28.class.getName(), options, List.of());
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result;
    }

    private static SafepointLogLine gcSafepoint(ChildJvm.Result result) {
        return result.lines().stream()
                .map(SafepointLogLine::parse)
                .flatMap(Optional::stream)
                .filter(line -> line.operation().equals("G1CollectFull"))
                .findFirst()
                .orElseThrow(() ->
                        new AssertionError("no G1CollectFull safepoint in:\n" + String.join("\n", result.lines())));
    }

    private static Traffic traffic(List<String> options, int inFlight, int requests) throws Exception {
        var result = ChildJvm.run(
                Q09_26.class.getName(), options, List.of(String.valueOf(inFlight), String.valueOf(requests)));
        assertThat(result.exitCode()).isZero();
        return Traffic.of(result.lines());
    }

    // The summary line Q09_26 prints after its run.
    private record Traffic(long young, long full, long youngMillis, long fullMillis) {
        static Traffic of(List<String> lines) {
            var matcher = TRAFFIC.matcher(lines.getLast());
            assertThat(matcher.matches()).as(lines.getLast()).isTrue();
            return new Traffic(
                    Long.parseLong(matcher.group(1)),
                    Long.parseLong(matcher.group(2)),
                    Long.parseLong(matcher.group(3)),
                    Long.parseLong(matcher.group(4)));
        }
    }

    private static long heapUsedMb(String report) {
        var matcher = HEAP_USED.matcher(report);
        assertThat(matcher.find()).as(report).isTrue();
        return Long.parseLong(matcher.group(1));
    }

    private static List<String> with(String... options) {
        List<String> all = new ArrayList<>(SMALL_HEAP);
        all.addAll(List.of(options));
        return all;
    }
}
