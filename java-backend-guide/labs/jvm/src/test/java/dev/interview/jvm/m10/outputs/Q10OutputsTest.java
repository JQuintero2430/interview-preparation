package dev.interview.jvm.m10.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m10.s01.CompilationLine;
import dev.interview.jvm.m10.s02.UncommonTrap;
import dev.interview.jvm.m10.s08.HeapFiller;
import dev.interview.jvm.m10.s10.NativeMemoryGrower;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import dev.interview.jvm.support.ChildJvm;
import java.io.IOException;
import java.lang.management.LockInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Question-bank claims of M10 (QB-M10-01 onwards). JIT decisions are fixed per JVM and depend on timing and load,
// so every program runs in a fresh child JVM and the tests assert invariants (M10 plan §1 "Nondeterminism"): the
// order of installed tiers, the OSR bytecode index, trap reasons and counts with a margin; never a compile id or a
// timestamp.
class Q10OutputsTest {

    private static final String Q02 = Q10_02.class.getName();
    private static final String DISCOUNT = Q02 + "::discount";
    private static final String SETTLE = Q02 + "::settle";
    private static final int SETTLE_LOOP_HEADER_BCI = 4;

    private static final String Q04 = Q10_04.class.getName();
    private static final int ROUNDS = 12;
    private static final List<String> TRAP_LOG = List.of("-Xlog:deoptimization=debug");
    private static final List<String> FULL_TRACES = List.of("-XX:-OmitStackTraceInFastThrow");

    private static final Pattern Q09_REVIEW_OLD = Pattern.compile("old total 2495000 in \\d+ ns");
    private static final Pattern Q09_REVIEW_NEW = Pattern.compile("new in \\d+ ns");
    private static final Pattern Q09_REVIEW_RATIO = Pattern.compile("speed-up \\d+x");
    private static final Pattern Q09_EVIDENCE =
            Pattern.compile("(stream|loop)#([12]) total=2495000 nanos=\\d+ classes=(\\d+)");

    private static final String Q15 = Q10_15.class.getSimpleName();
    private static final long Q15_RUN_NANOS = Duration.ofMillis(1_200).toNanos();
    private static final Map<String, String> Q15_SAMPLING = Map.of(
            "jdk.ExecutionSample#enabled", "true",
            "jdk.ExecutionSample#period", "10 ms",
            "jdk.ObjectAllocationSample#enabled", "true",
            "jdk.ObjectAllocationSample#throttle", "1000/s",
            "jdk.ObjectAllocationSample#stackTrace", "true");

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final Duration STATE_TIMEOUT = Duration.ofSeconds(10);

    private static final String Q17_STOCK = Q10_17.class.getName() + "$Stock";
    private static final String NONFAIR_SYNC = "java.util.concurrent.locks.ReentrantLock$NonfairSync";
    private static final String ADDRESS = "<(0x\\p{XDigit}+)>";

    private static final Pattern CREATE_VM = Pattern.compile("\\[startuptime\\] Create VM, (\\d+\\.\\d+) secs$");

    private static final Pattern Q24_DIRECT = Pattern.compile(
            "java\\.lang\\.OutOfMemoryError: Cannot reserve 1048576 bytes of direct buffer memory \\(allocated:"
                    + " (\\d+), limit: (\\d+)\\)");
    private static final long Q24_BUFFER = 1024 * 1024;

    private static final Class<?> Q26_GROWER = NativeMemoryGrower.class;
    private static final long Q26_GROWTH_KB = 64 * 1024;
    private static final Pattern Q26_OTHER_SITE = Pattern.compile("\\(malloc=\\d+KB type=Other \\+(\\d+)KB");

    private static final Pattern Q28_NUMBERS = Pattern.compile("max=(\\d+) total=(\\d+) free=(\\d+)");

    @Test
    @DisplayName("Q10.02 · the program prints its two results whatever the JIT does")
    void q10_02_results() throws Exception {
        assertThat(runQ02().lines()).contains("450000000000", "257142858");
    }

    @Test
    @DisplayName("Q10.02 · discount: C1 (tier 3, or tier 2 when C1 is late), then tier 4, and every C1 version retired"
            + " with \"made not entrant: not used\"")
    void q10_02_hotMethod() throws Exception {
        List<CompilationLine> lines = CompilationLine.forMethod(runQ02().lines(), DISCOUNT);

        List<Integer> installed = lines.stream()
                .filter(CompilationLine::installedCode)
                .map(CompilationLine::tier)
                .toList();
        assertThat(installed).isIn(List.of(3, 4), List.of(2, 4), List.of(2, 3, 4));
        assertThat(lines)
                .filteredOn(CompilationLine::madeNotEntrant)
                .allSatisfy(line -> assertThat(line.message()).isEqualTo("made not entrant: not used"))
                .extracting(CompilationLine::tier)
                .containsExactlyElementsOf(installed.subList(0, installed.size() - 1));
        assertThat(lines).noneMatch(CompilationLine::isOsr);
    }

    @Test
    @DisplayName("Q10.02 · settle: OSR compilations marked % at the loop header (@ 4), a tier-4 OSR version, and that"
            + " version retired by an uncommon trap when the loop exits")
    void q10_02_longLoop() throws Exception {
        List<CompilationLine> lines = CompilationLine.forMethod(runQ02().lines(), SETTLE);
        List<CompilationLine> osr =
                lines.stream().filter(CompilationLine::isOsr).toList();

        assertThat(osr)
                .isNotEmpty()
                .allSatisfy(line -> assertThat(line.osrBci()).isEqualTo(SETTLE_LOOP_HEADER_BCI));
        assertThat(osr)
                .filteredOn(CompilationLine::installedCode)
                .extracting(CompilationLine::tier)
                .contains(4);
        assertThat(osr)
                .filteredOn(line -> line.tier() == 4)
                .filteredOn(CompilationLine::madeNotEntrant)
                .extracting(CompilationLine::message)
                .containsExactly("made not entrant: uncommon trap");
    }

    @Test
    @DisplayName("Q10.04 · with -XX:-OmitStackTraceInFastThrow nearly every rare call of rateFor is an uncommon trap:"
            + " range_check, and from the second on with action none")
    void q10_04_everyRareCallDeoptimizes() throws Exception {
        List<String> output = runQ04("review", "rateFor", concat(FULL_TRACES, TRAP_LOG));
        List<UncommonTrap> traps = UncommonTrap.inMethod(output, Q04 + ".rateFor");

        assertThat(traps)
                .as("traps: %s", traps)
                .hasSizeGreaterThanOrEqualTo(ROUNDS - 2)
                .allSatisfy(trap -> assertThat(trap.reason()).isEqualTo("range_check"));
        assertThat(traps).filteredOn(trap -> trap.action().equals("none")).hasSizeGreaterThanOrEqualTo(ROUNDS - 3);
        assertThat(output)
                .filteredOn(line -> line.startsWith("logged: "))
                .allSatisfy(line ->
                        assertThat(line).isEqualTo("logged: 2 frames, message Index 7 out of bounds for length 3"));
    }

    @Test
    @DisplayName("Q10.04 · the fix deoptimizes at most once for the rare branch and returns the same results")
    void q10_04_fixTrapsAtMostOnce() throws Exception {
        List<String> fixed = runQ04("fixed", "rateForChecked", concat(FULL_TRACES, TRAP_LOG));
        List<String> review = runQ04("review", "rateFor", FULL_TRACES);

        assertThat(UncommonTrap.inMethod(fixed, Q04 + ".rateForChecked")).hasSizeLessThanOrEqualTo(1);
        assertThat(sumLine(fixed)).isEqualTo(sumLine(review));
    }

    @Test
    @DisplayName("Q10.04 · with the default flags the traps stop, and the exception caught at the end has no stack"
            + " trace and no message")
    void q10_04_defaultFlagsLoseTheStackTrace() throws Exception {
        List<String> output = runQ04("review", "rateFor", TRAP_LOG);
        List<String> logged =
                output.stream().filter(line -> line.startsWith("logged: ")).toList();

        assertThat(UncommonTrap.inMethod(output, Q04 + ".rateFor")).hasSizeLessThanOrEqualTo(3);
        assertThat(logged).hasSize(ROUNDS);
        assertThat(logged.getFirst()).isEqualTo("logged: 2 frames, message Index 7 out of bounds for length 3");
        assertThat(logged.getLast()).isEqualTo("logged: 0 frames, message null");
    }

    @Test
    @DisplayName("Q10.08 · -Xlog:startuptime reports the JVM's own creation (\"Create VM\") in well under a second")
    void q10_08_createVmIsFast() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q10_08.class.getName(), List.of("-Xlog:startuptime"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).contains("ready 2997");
        double seconds = result.lines().stream()
                .map(CREATE_VM::matcher)
                .filter(Matcher::find)
                .map(matcher -> Double.parseDouble(matcher.group(1)))
                .findFirst()
                .orElseThrow();
        assertThat(seconds).isLessThan(1.0);
    }

    @Test
    @DisplayName("Q10.09 · the code under review prints both timings and a speed-up, and both versions sum to the same"
            + " total")
    void q10_09_reviewPrintsASpeedUp() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q10_09.class.getName(), List.of(), List.of("review"));

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(3);
        assertThat(result.lines().get(0)).matches(Q09_REVIEW_OLD);
        assertThat(result.lines().get(1)).matches(Q09_REVIEW_NEW);
        assertThat(result.lines().get(2)).matches(Q09_REVIEW_RATIO);
    }

    @Test
    @DisplayName("Q10.09 · the first timed call of the stream version loads classes, and no later timed call loads any")
    void q10_09_firstCallPaysForClassLoading() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q10_09.class.getName(), List.of(), List.of("evidence"));

        assertThat(result.exitCode()).isZero();
        List<Matcher> calls = result.lines().stream()
                .map(Q09_EVIDENCE::matcher)
                .filter(Matcher::matches)
                .toList();
        assertThat(calls)
                .extracting(m -> m.group(1) + "#" + m.group(2))
                .containsExactly("stream#1", "stream#2", "loop#1", "loop#2");
        assertThat(Long.parseLong(calls.getFirst().group(3))).isPositive();
        assertThat(calls.subList(1, calls.size()))
                .allSatisfy(m -> assertThat(m.group(3)).isEqualTo("0"));
    }

    @Test
    @DisplayName("Q10.15 · CPU samples: the shared helper is the first application frame, and the path through"
            + " importCatalog holds more samples than the path through search")
    void q10_15_hotMethodAndHotPath(@TempDir Path dir) throws Exception {
        List<RecordedEvent> samples =
                onThread(recordCatalogService(dir), "jdk.ExecutionSample", "sampledThread", "catalog-worker");

        // The top frame can be JDK code that score calls (String.charAt, once charAt has seen non-Latin-1 strings
        // elsewhere in this JVM); the first frame of the application is the stable answer.
        long inScore =
                samples.stream().filter(firstApplicationFrameIs(Q15 + ".score")).count();
        long viaImport =
                samples.stream().filter(onStack(Q15 + ".importCatalog")).count();
        long viaSearch = samples.stream().filter(onStack(Q15 + ".search")).count();
        assertThat(samples).hasSizeGreaterThanOrEqualTo(30);
        assertThat(inScore).isGreaterThan(samples.size() / 2);
        assertThat(viaImport).as("import %d, search %d", viaImport, viaSearch).isGreaterThan(viaSearch * 3 / 2);
    }

    @Test
    @DisplayName("Q10.15 · allocation samples: the top frame is JDK code, and most of the sampled weight was allocated"
            + " under search, the path that is not the CPU leader")
    void q10_15_allocationSiteIsBelowTheTop(@TempDir Path dir) throws Exception {
        List<RecordedEvent> samples =
                onThread(recordCatalogService(dir), "jdk.ObjectAllocationSample", "eventThread", "catalog-worker");

        long totalWeight = samples.stream().mapToLong(s -> s.getLong("weight")).sum();
        long searchWeight = samples.stream()
                .filter(onStack(Q15 + ".search"))
                .mapToLong(s -> s.getLong("weight"))
                .sum();
        assertThat(samples).hasSizeGreaterThanOrEqualTo(10);
        assertThat(samples)
                .allSatisfy(sample -> assertThat(frames(sample))
                        .isNotEmpty()
                        .first()
                        .satisfies(top -> assertThat(top.getMethod().getType().getName())
                                .doesNotStartWith(Q10_15.class.getName())));
        assertThat(searchWeight).isGreaterThan(totalWeight / 2);
    }

    // Q10.16: one thread per blocking call, each waiting for something that never comes until the test releases it.
    // The monitor waiter can only be released by its holder leaving the monitor; every other waiter is interrupted.
    @Test
    @DisplayName("Q10.16 · per blocking call: the state a thread reports, the class of the object it waits on, and"
            + " whether the JVM knows an owner")
    void q10_16_waitsByCall() throws Exception {
        var cache = new Q16PriceCache();
        var waitTarget = new Q16PriceCache();
        var lock = new ReentrantLock();
        var holdersIn = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        Thread monitorHolder = daemon("monitor-holder", () -> {
            synchronized (cache) {
                holdersIn.countDown();
                release.await();
            }
        });
        Thread lockHolder = daemon("lock-holder", () -> {
            lock.lock();
            try {
                holdersIn.countDown();
                release.await();
            } finally {
                lock.unlock();
            }
        });
        holdersIn.await();
        var queue = new ArrayBlockingQueue<String>(1);
        var neverRun = new FutureTask<String>(() -> "never");
        var neverCompleted = new CompletableFuture<String>();
        Map<String, Thread> waiters = new LinkedHashMap<>();
        waiters.put("synchronized", daemon("enters-monitor", () -> {
            synchronized (cache) {
                cache.hits++;
            }
        }));
        waiters.put("Object.wait", daemon("waits-on-object", () -> {
            synchronized (waitTarget) {
                waitTarget.wait();
            }
        }));
        waiters.put("Thread.sleep", daemon("sleeps", () -> Thread.sleep(Duration.ofMinutes(5))));
        waiters.put("ReentrantLock.lock", daemon("locks-reentrant-lock", lock::lockInterruptibly));
        waiters.put("Semaphore.acquire", daemon("acquires-semaphore", () -> new Semaphore(0).acquire()));
        waiters.put("BlockingQueue.take", daemon("takes-from-queue", queue::take));
        waiters.put("BlockingQueue.poll(timeout)", daemon("polls-queue", () -> queue.poll(5, TimeUnit.MINUTES)));
        waiters.put("Future.get", daemon("gets-future", neverRun::get));
        waiters.put("CompletableFuture.join", daemon("joins-completable-future", neverCompleted::join));
        try {
            Map<String, String> seen = new LinkedHashMap<>();
            for (var waiter : waiters.entrySet()) {
                awaitWaiting(waiter.getValue());
                seen.put(
                        waiter.getKey(),
                        describe(THREADS.getThreadInfo(waiter.getValue().threadId())));
            }
            assertThat(seen)
                    .containsExactly(
                            Map.entry(
                                    "synchronized",
                                    "BLOCKED " + Q16PriceCache.class.getName() + " owner=monitor-holder"),
                            Map.entry("Object.wait", "WAITING " + Q16PriceCache.class.getName() + " owner=none"),
                            Map.entry("Thread.sleep", "TIMED_WAITING none owner=none"),
                            Map.entry("ReentrantLock.lock", "WAITING " + NONFAIR_SYNC + " owner=lock-holder"),
                            Map.entry(
                                    "Semaphore.acquire",
                                    "WAITING java.util.concurrent.Semaphore$NonfairSync owner=none"),
                            Map.entry(
                                    "BlockingQueue.take",
                                    "WAITING java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject"
                                            + " owner=none"),
                            Map.entry(
                                    "BlockingQueue.poll(timeout)",
                                    "TIMED_WAITING"
                                            + " java.util.concurrent.locks.AbstractQueuedSynchronizer$ConditionObject"
                                            + " owner=none"),
                            Map.entry("Future.get", "WAITING java.util.concurrent.FutureTask owner=none"),
                            Map.entry(
                                    "CompletableFuture.join",
                                    "WAITING java.util.concurrent.CompletableFuture$Signaller owner=none"));
        } finally {
            release.countDown();
            waiters.values().forEach(Thread::interrupt);
            monitorHolder.join(STATE_TIMEOUT);
            lockHolder.join(STATE_TIMEOUT);
        }
    }

    @Test
    @DisplayName("Q10.17 · the deadlock report names exactly the two threads of the cycle, one waiting for the"
            + " ReentrantLock and one for the Stock monitor; the threads queued behind them are not in it")
    void q10_17_deadlockReport(@TempDir Path dir) throws Exception {
        String dump = q17Dump(dir);
        String report = between(dump, "Found one Java-level deadlock:", "Java stack information for the threads");

        assertThat(dump).contains("Found 1 deadlock.");
        assertThat(Pattern.compile("\"([^\"]+)\"").matcher(report).results().map(match -> match.group(1)))
                .containsOnly("order-worker-1", "ledger-flusher");
        assertThat(report)
                .containsPattern("\"order-worker-1\":\n  waiting for ownable synchronizer 0x\\p{XDigit}+, \\(a "
                        + Pattern.quote(NONFAIR_SYNC) + "\\),\n  which is held by \"ledger-flusher\"")
                .containsPattern("\"ledger-flusher\":\n  waiting to lock monitor 0x\\p{XDigit}+ \\(object"
                        + " 0x\\p{XDigit}+, a " + Pattern.quote(Q17_STOCK) + "\\),\n  which is held by"
                        + " \"order-worker-1\"");
    }

    @Test
    @DisplayName("Q10.17 · the queued threads point at the cycle: three request threads BLOCKED on the monitor"
            + " order-worker-1 holds, the report job parked on the lock ledger-flusher owns (visible with -l)")
    void q10_17_queuedThreads(@TempDir Path dir) throws Exception {
        String dump = q17Dump(dir);
        String stock =
                group(entry(dump, "order-worker-1"), "- locked " + ADDRESS + " \\(a " + Pattern.quote(Q17_STOCK));
        String ledger = group(
                entry(dump, "ledger-flusher"),
                "Locked ownable synchronizers:\n\t- " + ADDRESS + " \\(a " + Pattern.quote(NONFAIR_SYNC));

        for (String request : List.of("http-nio-8080-exec-1", "http-nio-8080-exec-2", "http-nio-8080-exec-3")) {
            String entry = entry(dump, request);
            assertThat(entry).contains("java.lang.Thread.State: BLOCKED (on object monitor)");
            assertThat(group(entry, "- waiting to lock " + ADDRESS)).isEqualTo(stock);
        }
        String report = entry(dump, "report-job");
        assertThat(report).contains("java.lang.Thread.State: WAITING (parking)");
        assertThat(group(report, "- parking to wait for\\s+" + ADDRESS)).isEqualTo(ledger);
        assertThat(entry(dump, "ledger-flusher")).contains("java.lang.Thread.State: BLOCKED (on object monitor)");
        assertThat(entry(dump, "order-worker-1")).contains("java.lang.Thread.State: WAITING (parking)");
    }

    @Test
    @DisplayName("Q10.18 · one pool for requests and their parts: a burst as large as the pool parks every worker on"
            + " a part's FutureTask, the parts stay queued, nothing completes and no deadlock is reported")
    void q10_18_sharedPoolStarves() throws Exception {
        ThreadPoolExecutor shared = Q10_18.pool("quote-worker", 2);
        try {
            var service = new Q10_18.QuoteService(shared, shared);
            List<Future<Long>> burst =
                    List.of(service.handle(List.of("A-1", "B-22")), service.handle(List.of("C-333", "D-4444")));
            List<Thread> workers = poolThreads("quote-worker-", 2);
            for (Thread worker : workers) {
                awaitWaiting(worker);
                ThreadInfo info = THREADS.getThreadInfo(worker.threadId());
                assertThat(describe(info)).isEqualTo("WAITING java.util.concurrent.FutureTask owner=none");
            }
            assertThat(shared.getQueue()).hasSize(4);
            assertThat(shared.getActiveCount()).isEqualTo(2);
            assertThat(THREADS.findDeadlockedThreads()).isNull();
            assertThat(burst).noneMatch(Future::isDone);
        } finally {
            shared.shutdownNow();
            assertThat(shared.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("Q10.18 · the fix, a separate pool for the parts: the same burst completes with the right totals")
    void q10_18_separatePoolsComplete() throws Exception {
        ThreadPoolExecutor requests = Q10_18.pool("quote-request", 2);
        ThreadPoolExecutor parts = Q10_18.pool("quote-part", 2);
        try {
            var service = new Q10_18.QuoteService(requests, parts);
            Future<Long> first = service.handle(List.of("A-1", "B-22"));
            Future<Long> second = service.handle(List.of("C-333", "D-4444"));
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(700L);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(1_100L);
        } finally {
            requests.shutdownNow();
            parts.shutdownNow();
        }
    }

    @Test
    @DisplayName("Q10.19 · heap OOM with -XX:+ExitOnOutOfMemoryError: exit 3, the heap dump and the GC log are"
            + " written, the flight recording is lost (dumponexit file empty, repository chunk unreadable)")
    void q10_19_exitLosesTheRecording(@TempDir Path dir) throws Exception {
        ChildJvm.Result result = runPolicy(dir, List.of("-XX:+ExitOnOutOfMemoryError"));

        assertThat(result.exitCode()).as("child output %s", result.lines()).isEqualTo(3);
        assertThat(result.lines()).contains("Terminating due to java.lang.OutOfMemoryError: Java heap space");
        assertThat(files(dir.resolve("dumps"))).singleElement().satisfies(dump -> {
            assertThat(dump.getFileName().toString()).matches("java_pid\\d+\\.hprof\\.gz");
            assertThat(Files.size(dump)).isPositive();
        });
        assertThat(files(dir.resolve("logs")))
                .anySatisfy(log -> assertThat(log.getFileName().toString()).matches("gc-\\d+\\.log"));
        assertThat(exitRecording(dir))
                .satisfies(file -> assertThat(Files.size(file)).isZero());
        Path chunk = repositoryChunk(dir);
        assertThatThrownBy(() -> RecordingFile.readAllEvents(chunk)).isInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("Q10.19 · heap OOM with -XX:+CrashOnOutOfMemoryError: an hs_err file, an emergency recording"
            + " hs_err_pid<pid>.jfr in the dumppath directory and a readable repository chunk, both with the GC events")
    void q10_19_crashKeepsTheRepository(@TempDir Path dir) throws Exception {
        ChildJvm.Result result = runPolicy(dir, List.of("-XX:+CrashOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash"));

        assertThat(result.exitCode()).as("child output %s", result.lines()).isNotIn(0, 3);
        assertThat(result.lines()).contains("Aborting due to java.lang.OutOfMemoryError: Java heap space");
        assertThat(files(dir.resolve("logs")))
                .anySatisfy(log -> assertThat(log.getFileName().toString()).matches("hs_err_pid\\d+\\.log"));
        assertThat(Files.size(exitRecording(dir))).isZero();
        Path emergency = files(dir.resolve("jfr")).stream()
                .filter(file -> file.getFileName().toString().matches("hs_err_pid\\d+\\.jfr"))
                .findFirst()
                .orElseThrow();
        for (Path recording : List.of(emergency, repositoryChunk(dir))) {
            assertThat(RecordingFile.readAllEvents(recording))
                    .anyMatch(event -> event.getEventType().getName().equals("jdk.GarbageCollection"));
        }
    }

    @Test
    @DisplayName("Q10.19 · heap OOM with neither flag: the dumponexit recording comes from a shutdown hook that runs"
            + " in the full heap; under G1 it is empty or written (both seen), under Serial it was written")
    void q10_19_shutdownHookRunsInAFullHeap(@TempDir Path dir) throws Exception {
        ChildJvm.Result g1 = runPolicy(dir.resolve("g1"), List.of("-XX:+UseG1GC"));
        ChildJvm.Result serial = runPolicy(dir.resolve("serial"), List.of("-XX:+UseSerialGC"));

        assertThat(List.of(g1.exitCode(), serial.exitCode())).containsOnly(1);
        Path g1Recording = exitRecording(dir.resolve("g1"));
        if (Files.size(g1Recording) > 0) {
            assertThat(RecordingFile.readAllEvents(g1Recording)).isNotEmpty();
        }
        assertThat(RecordingFile.readAllEvents(exitRecording(dir.resolve("serial"))))
                .anyMatch(event -> event.getEventType().getName().equals("jdk.GarbageCollection"));
    }

    static final class Q16PriceCache {
        int hits;
    }

    @FunctionalInterface
    private interface Blocking {
        void run() throws Exception;
    }

    // Interrupts end every wait in the Q10.16 and Q10.18 threads; the test releases them in finally.
    @Test
    @DisplayName("Q10.24 · A: direct buffers under -Xmx32m end with \"Cannot reserve\", and the limit in the message is"
            + " the maximum heap the program printed")
    void q10_24_responsesHitTheDirectLimit() throws Exception {
        ChildJvm.Result result = runQ24("responses", "-Xmx32m");

        assertThat(result.exitCode()).isEqualTo(1);
        long maxMemory = Long.parseLong(group(String.join("\n", result.lines()), "maxMemory=(\\d+)"));
        Matcher message = Q24_DIRECT.matcher(String.join("\n", result.lines()));
        assertThat(message.find())
                .as("direct-buffer message in %s", result.lines())
                .isTrue();
        long allocated = Long.parseLong(message.group(1));
        long limit = Long.parseLong(message.group(2));
        assertThat(limit).isEqualTo(maxMemory);
        assertThat(allocated).isLessThanOrEqualTo(limit).isGreaterThan(limit - Q24_BUFFER);
    }

    @Test
    @DisplayName("Q10.24 · B: hidden classes under -Xmx512m -XX:MaxMetaspaceSize=24m end with \"Metaspace\"")
    void q10_24_tenantsExhaustMetaspace() throws Exception {
        ChildJvm.Result result = runQ24("tenants", "-Xmx512m", "-XX:MaxMetaspaceSize=24m");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines()).contains("Exception in thread \"main\" java.lang.OutOfMemoryError: Metaspace");
    }

    @Test
    @DisplayName("Q10.24 · C: new byte[0x7fffffff] under -Xmx3g ends with \"Requested array size exceeds VM limit\"")
    void q10_24_corruptLengthIsRefusedBeforeAnyMemory() throws Exception {
        ChildJvm.Result result = runQ24("frame", "-Xmx3g");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines())
                .contains("Exception in thread \"main\" java.lang.OutOfMemoryError: Requested array size exceeds VM"
                        + " limit");
    }

    @Test
    @DisplayName("Q10.24 · D: one 200 MiB long[] under -Xmx128m ends with \"Java heap space\", with its stack trace")
    void q10_24_oneRequestLargerThanTheHeap() throws Exception {
        ChildJvm.Result result = runQ24("export", "-Xmx128m");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.lines())
                .contains("Exception in thread \"main\" java.lang.OutOfMemoryError: Java heap space")
                .anyMatch(line -> line.contains("Q10_24.export("));
    }

    @Test
    @DisplayName("Q10.26 · detail commands against a JVM started with summary tracking answer \"Detail tracking is"
            + " not enabled\" and exit 0")
    void q10_26_detailNeedsDetailAtStartUp(@TempDir Path dir) throws Exception {
        try (var jvm = RunningJvm.start(Q26_GROWER, List.of("-XX:NativeMemoryTracking=summary", "-Xmx32m"), dir)) {
            var result = JdkTool.jcmd(jvm.pid(), "VM.native_memory", "detail");

            assertThat(result.exitCode()).isZero();
            assertThat(result.lines()).contains("Detail tracking is not enabled");
        }
    }

    @Test
    @DisplayName("Q10.26 · detail.diff puts the 64 MiB of direct buffers on one call site of type Other whose frames"
            + " are native code, never the Java method that allocated them")
    void q10_26_detailDiffNamesNativeCallSites(@TempDir Path dir) throws Exception {
        var options = List.of("-XX:NativeMemoryTracking=detail", "-Dm10.grow=direct", "-Xmx64m");
        try (var jvm = RunningJvm.start(Q26_GROWER, options, dir)) {
            assertThat(JdkTool.jcmd(jvm.pid(), "VM.native_memory", "baseline").lines())
                    .contains("Baseline taken");
            Files.createFile(dir.resolve("grow"));
            awaitLine(jvm, line -> line.startsWith("grown "));
            List<String> diff =
                    JdkTool.jcmd(jvm.pid(), "VM.native_memory", "detail.diff").lines();

            List<List<String>> otherSites = callSites(diff).stream()
                    .filter(site -> growthKb(site, Q26_OTHER_SITE) >= Q26_GROWTH_KB)
                    .toList();
            assertThat(otherSites).hasSize(1);
            assertThat(otherSites.getFirst())
                    .noneMatch(line -> line.contains("NativeMemoryGrower") || line.contains("ByteBuffer"));
        }
    }

    @Test
    @DisplayName("Q10.28 · G1, -Xms16m -Xmx64m: maxMemory is -Xmx, totalMemory starts near -Xms and grows as the heap"
            + " is used, freeMemory is part of totalMemory")
    void q10_28_runtimeMemoryNumbers() throws Exception {
        ChildJvm.Result result =
                ChildJvm.run(Q10_28.class.getName(), List.of("-XX:+UseG1GC", "-Xms16m", "-Xmx64m"), List.of());

        assertThat(result.exitCode()).isZero();
        long[] start = q28Numbers(result.lines(), "start");
        long[] kept = q28Numbers(result.lines(), "kept 40 MiB");
        assertThat(start[0]).isEqualTo(64L << 20);
        assertThat(kept[0]).isEqualTo(start[0]);
        assertThat(start[1]).isGreaterThanOrEqualTo(16L << 20).isLessThan(32L << 20);
        assertThat(kept[1]).isGreaterThan(start[1] + (24L << 20)).isLessThanOrEqualTo(kept[0]);
        assertThat(start[2]).isLessThan(start[1]);
        assertThat(kept[2]).isLessThan(kept[1]);
    }

    @Test
    @DisplayName("Q10.28 · Serial, -Xmx64m: maxMemory reports less than -Xmx")
    void q10_28_serialMaxMemoryIsBelowXmx() throws Exception {
        ChildJvm.Result result =
                ChildJvm.run(Q10_28.class.getName(), List.of("-XX:+UseSerialGC", "-Xms16m", "-Xmx64m"), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(q28Numbers(result.lines(), "start")[0]).isLessThan(64L << 20).isGreaterThan(56L << 20);
    }

    private static ChildJvm.Result runQ24(String program, String... options) throws Exception {
        return ChildJvm.run(Q10_24.class.getName(), List.of(options), List.of(program));
    }

    private static void awaitLine(RunningJvm jvm, Predicate<String> line) throws IOException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (System.nanoTime() < deadline) {
            if (jvm.output().stream().anyMatch(line)) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(20).toNanos());
        }
        throw new AssertionError("expected line never printed: " + jvm.output());
    }

    // The call-site blocks of an NMT detail report: the frame lines of one site followed by its "(malloc=…)" line,
    // separated from the next site by a blank line.
    private static List<List<String>> callSites(List<String> lines) {
        List<List<String>> sites = new ArrayList<>();
        List<String> current = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank()) {
                if (!current.isEmpty()) {
                    sites.add(List.copyOf(current));
                }
                current = new ArrayList<>();
            } else {
                current.add(line);
            }
        }
        if (!current.isEmpty()) {
            sites.add(List.copyOf(current));
        }
        return sites;
    }

    private static long growthKb(List<String> site, Pattern sizeLine) {
        return site.stream()
                .map(sizeLine::matcher)
                .filter(Matcher::find)
                .mapToLong(matcher -> Long.parseLong(matcher.group(1)))
                .findFirst()
                .orElse(0);
    }

    // max, total, free from the line "<moment>: max=… total=… free=…".
    private static long[] q28Numbers(List<String> lines, String moment) {
        String line = lines.stream()
                .filter(candidate -> candidate.startsWith(moment + ": "))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no '" + moment + "' line in " + lines));
        Matcher matcher = Q28_NUMBERS.matcher(line);
        assertThat(matcher.find()).as(line).isTrue();
        return new long[] {
            Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2)), Long.parseLong(matcher.group(3))
        };
    }

    private static Thread daemon(String name, Blocking body) {
        return Thread.ofPlatform().name(name).daemon().start(() -> {
            try {
                body.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    // A thread's state is only observable: poll it with a deadline (no API signals "now waiting").
    private static void awaitWaiting(Thread thread) {
        long deadline = System.nanoTime() + STATE_TIMEOUT.toNanos();
        while (!waitingOrBlocked(thread.getState())) {
            assertThat(System.nanoTime())
                    .as("%s never waited", thread.getName())
                    .isLessThan(deadline);
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
    }

    private static boolean waitingOrBlocked(Thread.State state) {
        return state == Thread.State.BLOCKED || state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING;
    }

    private static String describe(ThreadInfo info) {
        LockInfo lock = info.getLockInfo();
        String owner = info.getLockOwnerName();
        return info.getThreadState() + " " + (lock == null ? "none" : lock.getClassName()) + " owner="
                + (owner == null ? "none" : owner);
    }

    private static List<Thread> poolThreads(String prefix, int expected) {
        long deadline = System.nanoTime() + STATE_TIMEOUT.toNanos();
        List<Thread> found = List.of();
        while (found.size() < expected && System.nanoTime() < deadline) {
            found = Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> thread.getName().startsWith(prefix))
                    .toList();
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
        assertThat(found).hasSize(expected);
        return found;
    }

    private static String q17Dump(Path dir) throws Exception {
        try (RunningJvm service = RunningJvm.start(Q10_17.class, List.of(), dir)) {
            JdkTool.Result dump = JdkTool.run("jcmd", String.valueOf(service.pid()), "Thread.print", "-l");
            assertThat(dump.exitCode()).as("jcmd output %s", dump.lines()).isZero();
            return dump.text();
        }
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        int to = text.indexOf(end, from);
        assertThat(from).as("'%s' in the dump", start).isNotNegative();
        assertThat(to).as("'%s' in the dump", end).isGreaterThan(from);
        return text.substring(from, to);
    }

    // One thread's entry: from its header line to the blank line before the next thread's header.
    private static String entry(String dump, String threadName) {
        int from = dump.indexOf("\n\"" + threadName + "\" #");
        assertThat(from).as("entry of %s", threadName).isNotNegative();
        int to = dump.indexOf("\n\n\"", from + 1);
        return to < 0 ? dump.substring(from) : dump.substring(from, to);
    }

    private static String group(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertThat(matcher.find()).as("/%s/ in %s", regex, text).isTrue();
        return matcher.group(1);
    }

    // The Q10.19 policy: dump, GC log and error file to their own directories, a continuous recording with its
    // repository and its emergency dump path (dumppath, otherwise the working directory) on the same volume and a dump
    // on exit; extra holds the out-of-memory flag under test.
    private static ChildJvm.Result runPolicy(Path dir, List<String> extra) throws Exception {
        for (String sub : List.of("dumps", "logs", "jfr")) {
            Files.createDirectories(dir.resolve(sub));
        }
        List<String> options = new ArrayList<>(List.of(
                "-Xmx32m",
                "-XX:+HeapDumpOnOutOfMemoryError",
                "-XX:HeapDumpPath=" + dir.resolve("dumps"),
                "-XX:HeapDumpGzipLevel=1",
                "-XX:ErrorFile=" + dir.resolve("logs") + "/hs_err_pid%p.log",
                "-Xlog:gc*,safepoint:file=" + dir.resolve("logs") + "/gc-%p.log:time,uptime,level,tags"
                        + ":filecount=10,filesize=20m",
                "-XX:FlightRecorderOptions:repository=" + dir.resolve("jfr").resolve("repository") + ",dumppath="
                        + dir.resolve("jfr"),
                "-XX:StartFlightRecording=name=continuous,maxage=30m,maxsize=200m,dumponexit=true,filename="
                        + dir.resolve("jfr") + "/exit-%p.jfr"));
        options.addAll(extra);
        return ChildJvm.run(HeapFiller.class.getName(), options, List.of());
    }

    private static List<Path> files(Path directory) throws IOException {
        try (Stream<Path> walk = Files.walk(directory)) {
            return walk.filter(Files::isRegularFile).toList();
        }
    }

    private static Path exitRecording(Path dir) throws IOException {
        return files(dir.resolve("jfr")).stream()
                .filter(file -> file.getFileName().toString().matches("exit-\\d+\\.jfr"))
                .findFirst()
                .orElseThrow();
    }

    private static Path repositoryChunk(Path dir) throws IOException {
        return files(dir.resolve("jfr").resolve("repository")).stream()
                .filter(file -> file.getFileName().toString().endsWith(".jfr"))
                .findFirst()
                .orElseThrow();
    }

    private static Path recordCatalogService(Path dir) throws Exception {
        Path file = dir.resolve("catalog.jfr");
        try (var recording = new Recording()) {
            recording.setSettings(Q15_SAMPLING);
            recording.start();
            Thread.ofPlatform()
                    .name("catalog-worker")
                    .start(() -> {
                        long end = System.nanoTime() + Q15_RUN_NANOS;
                        while (System.nanoTime() < end) {
                            q15Sink += Q10_15.serve(20);
                        }
                    })
                    .join();
            recording.stop();
            recording.dump(file);
        }
        return file;
    }

    private static volatile long q15Sink;

    private static List<RecordedEvent> onThread(Path file, String eventName, String threadField, String threadName)
            throws Exception {
        return RecordingFile.readAllEvents(file).stream()
                .filter(event -> event.getEventType().getName().equals(eventName))
                .filter(event -> event.getThread(threadField) != null
                        && threadName.equals(event.getThread(threadField).getJavaName()))
                .toList();
    }

    // "Q10_15.score": the simple class name and the method name of a frame.
    private static String method(RecordedFrame frame) {
        String type = frame.getMethod().getType().getName();
        return type.substring(type.lastIndexOf('.') + 1) + "."
                + frame.getMethod().getName();
    }

    private static List<RecordedFrame> frames(RecordedEvent event) {
        RecordedStackTrace stack = event.getStackTrace();
        return stack == null ? List.of() : stack.getFrames();
    }

    private static Predicate<RecordedEvent> firstApplicationFrameIs(String method) {
        return event -> frames(event).stream()
                .filter(frame -> frame.getMethod().getType().getName().equals(Q10_15.class.getName()))
                .findFirst()
                .map(frame -> method(frame).equals(method))
                .orElse(false);
    }

    private static Predicate<RecordedEvent> onStack(String method) {
        return event -> frames(event).stream().anyMatch(frame -> method(frame).equals(method));
    }

    private static ChildJvm.Result runQ02() throws Exception {
        List<String> options = List.of(
                "-XX:+PrintCompilation", "-XX:CompileCommand=quiet", "-XX:CompileOnly=" + DISCOUNT + "," + SETTLE);
        ChildJvm.Result result = ChildJvm.run(Q02, options, List.of());
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result;
    }

    private static List<String> runQ04(String mode, String method, List<String> extraOptions) throws Exception {
        List<String> options =
                concat(extraOptions, List.of("-XX:CompileCommand=quiet", "-XX:CompileOnly=" + Q04 + "::" + method));
        ChildJvm.Result result = ChildJvm.run(Q04, options, List.of(mode, String.valueOf(ROUNDS)));
        assertThat(result.exitCode()).as("child output %s", result.lines()).isZero();
        return result.lines();
    }

    private static String sumLine(List<String> output) {
        return output.stream()
                .filter(line -> line.startsWith("sum "))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> concat(List<String> first, List<String> second) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        return all;
    }
}
