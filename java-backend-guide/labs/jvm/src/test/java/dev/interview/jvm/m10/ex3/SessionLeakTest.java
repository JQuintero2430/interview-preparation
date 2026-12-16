package dev.interview.jvm.m10.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.ex3.HistogramDiff.ClassGrowth;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import dev.interview.jvm.support.ChildJvm;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Exercise 10.3, routes R4 (child JVM with fixed flags), R6 (jcmd against the running child) and R1 (in-process).
// Every child runs with -Xmx64m and the Serial collector, so System.gc() is a full collection and each round's reading
// is the old generation's floor. Margins are wide: the shipped service keeps about 1 MB per round of 500 requests.
class SessionLeakTest {

    private static final long MB = 1024 * 1024;
    private static final int ROUNDS = 10;
    private static final int TRAFFIC_ROUNDS = 3;
    private static final List<String> SESSION_CLASSES =
            List.of(RequestSession.class.getName(), RepriceListener.class.getName());

    @Test
    @DisplayName("Ex10.3 · (1) the shipped service raises old-generation usage after collection in every round")
    void shippedServiceRaisesTheFloor() throws Exception {
        List<Long> floors = floors("leaky");

        assertThat(floors).hasSize(ROUNDS);
        for (int i = 1; i < floors.size(); i++) {
            assertThat(floors.get(i) - floors.get(i - 1))
                    .as("round %d over round %d in %s", i + 1, i, floors)
                    .isGreaterThan(MB / 2);
        }
    }

    @Test
    @DisplayName("Ex10.3 · (2) two class histograms around the traffic rank the session classes first among class-path"
            + " classes")
    void histogramDiffRanksTheLeakingClasses(@TempDir Path workDir) throws Exception {
        HistogramDiff diff = diffAroundTraffic("leaky", workDir);

        List<ClassGrowth> top = diff.classPathGrowth().subList(0, 2);
        assertThat(top).extracting(ClassGrowth::className).containsExactlyInAnyOrderElementsOf(SESSION_CLASSES);
        assertThat(top)
                .extracting(ClassGrowth::instances)
                .containsOnly((long) TRAFFIC_ROUNDS * SessionTraffic.REQUESTS_PER_ROUND);
    }

    @Test
    @DisplayName("Ex10.3 · (3) a live heap dump taken in the child with dumpHeap is a non-empty HPROF file")
    void heapDumpOfTheChild(@TempDir Path workDir) throws Exception {
        Path leaky = dumpAfterRounds("leaky", Files.createDirectory(workDir.resolve("leaky")));
        Path fixed = dumpAfterRounds("fixed", Files.createDirectory(workDir.resolve("fixed")));

        for (Path dump : List.of(leaky, fixed)) {
            assertThat(dump).exists().isRegularFile();
            assertThat(dump.getFileName().toString()).endsWith(".hprof");
            assertThat(header(dump)).isEqualTo("JAVA PROFILE 1.0.2");
        }
        // ten rounds of about 1 MB stay reachable in the shipped service and are in its live dump
        assertThat(Files.size(leaky) - Files.size(fixed)).isGreaterThan(5 * MB);
    }

    @Test
    @DisplayName("Ex10.3 · (4) the fixed service keeps old-generation usage after collection flat over the same rounds")
    void fixedServiceKeepsTheFloorFlat() throws Exception {
        List<Long> floors = floors("fixed");

        assertThat(floors).hasSize(ROUNDS);
        // a bounded working set moves up and down as survivors are compacted, but its peak in the second half of the
        // run is no higher than in the first half
        int half = floors.size() / 2;
        assertThat(peak(floors.subList(half, floors.size())))
                .as("second half vs first half of %s", floors)
                .isLessThanOrEqualTo(peak(floors.subList(0, half)) + MB / 2);
    }

    @Test
    @DisplayName("Ex10.3 · (4) after the fix, the histogram diff no longer ranks the session classes")
    void histogramDiffAfterTheFix(@TempDir Path workDir) throws Exception {
        HistogramDiff diff = diffAroundTraffic("fixed", workDir);

        assertThat(diff.growth()).extracting(ClassGrowth::className).doesNotContainAnyElementsOf(SESSION_CLASSES);
    }

    @Test
    @DisplayName("Ex10.3 · (4) the fixed service holds at most its capacity of sessions and listeners, the shipped one"
            + " holds all")
    void fixedServiceIsBounded() {
        var shippedFeed = new PriceFeed();
        var fixedFeed = new PriceFeed();
        SessionService shipped = new LeakySessionService(shippedFeed, 16);
        var fixed = new FixedSessionService(fixedFeed, 16, 100);

        for (long id = 0; id < 1_000; id++) {
            shipped.handle(id);
            fixed.handle(id);
        }
        fixedFeed.publish("sku-1", 7);

        assertThat(shipped.openSessions()).isEqualTo(1_000);
        assertThat(shippedFeed.listenerCount()).isEqualTo(1_000);
        assertThat(fixed.openSessions()).isEqualTo(100);
        assertThat(fixedFeed.listenerCount()).isEqualTo(100);
        assertThat(fixed.session(0)).isEmpty();
        assertThat(fixed.session(999))
                .hasValueSatisfying(
                        session -> assertThat(session.lastPriceCents()).isEqualTo(7));
    }

    @Test
    @DisplayName("Ex10.3 · (5) with ExitOnOutOfMemoryError the shipped service exits with the OOM message instead of"
            + " running on")
    void exitsOnOutOfMemory() throws Exception {
        int asked = 1_000;
        var result = run("leaky", List.of("-XX:+ExitOnOutOfMemoryError"), List.of(String.valueOf(asked)));

        assertThat(result.exitCode()).isEqualTo(3);
        assertThat(result.lines()).contains("Terminating due to java.lang.OutOfMemoryError: Java heap space");
        // the floors had been rising for dozens of rounds before the end, and the run stopped far short of the rounds
        // asked for
        assertThat(roundLines(result.lines())).hasSizeBetween(ROUNDS, asked - 1);
    }

    // One round to warm up (the fixed cache fills), a histogram, three more rounds, another histogram.
    private static HistogramDiff diffAroundTraffic(String service, Path workDir) throws Exception {
        try (var child = RunningJvm.start(SessionTraffic.class, options(service), workDir)) {
            runRound(child, workDir, 1);
            List<String> before = histogram(child);
            for (int round = 2; round <= 1 + TRAFFIC_ROUNDS; round++) {
                runRound(child, workDir, round);
            }
            return HistogramDiff.parse(before, histogram(child));
        }
    }

    private static List<String> histogram(RunningJvm child) throws Exception {
        var result = JdkTool.jcmd(child.pid(), "GC.class_histogram");
        assertThat(result.exitCode()).as(result.text()).isZero();
        return result.lines();
    }

    private static void runRound(RunningJvm child, Path workDir, int round) throws Exception {
        Files.createFile(workDir.resolve("round"));
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (child.output().stream().noneMatch(line -> line.startsWith("round " + round + " "))) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no round " + round + " in " + child.output());
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
    }

    private static Path dumpAfterRounds(String service, Path directory) throws Exception {
        var result = run(service, List.of(), List.of(String.valueOf(ROUNDS), directory.toString()));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return result.lines().stream()
                .filter(line -> line.startsWith("dump "))
                .map(line -> Path.of(line.substring("dump ".length())))
                .findFirst()
                .orElseThrow();
    }

    private static String header(Path dump) throws Exception {
        try (InputStream in = Files.newInputStream(dump)) {
            return new String(in.readNBytes("JAVA PROFILE 1.0.2".length()), StandardCharsets.US_ASCII);
        }
    }

    private static List<Long> floors(String service) throws Exception {
        var result = run(service, List.of(), List.of(String.valueOf(ROUNDS)));
        assertThat(result.exitCode()).as(String.join("\n", result.lines())).isZero();
        return roundLines(result.lines());
    }

    private static List<Long> roundLines(List<String> lines) {
        return lines.stream()
                .filter(line -> line.startsWith("round "))
                .map(line -> Long.parseLong(line.split(" ")[2]))
                .toList();
    }

    private static ChildJvm.Result run(String service, List<String> extraOptions, List<String> arguments)
            throws Exception {
        List<String> jvmOptions = new ArrayList<>(options(service));
        jvmOptions.addAll(extraOptions);
        return ChildJvm.run(SessionTraffic.class.getName(), jvmOptions, arguments);
    }

    private static List<String> options(String service) {
        return List.of("-Xmx64m", "-XX:+UseSerialGC", "-Dm10.service=" + service);
    }

    private static long peak(List<Long> values) {
        return values.stream().mapToLong(Long::longValue).max().orElseThrow();
    }
}
