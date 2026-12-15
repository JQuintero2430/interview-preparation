package dev.interview.jvm.m10.ex2;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m10.ex2.ThreadDumpReport.Contention;
import dev.interview.jvm.m10.ex2.ThreadDumpReport.HotStack;
import dev.interview.jvm.m10.ex2.ThreadDumpReport.StuckThread;
import dev.interview.jvm.m10.s07.BusyService;
import dev.interview.jvm.m10.s07.Deadlocks;
import dev.interview.jvm.m10.support.JdkTool;
import dev.interview.jvm.m10.support.RunningJvm;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

// Exercise 10.2 against real dumps (route R6): child JVMs that hold a monitor deadlock and a ReentrantLock deadlock
// (DeadlockedService), a contended monitor and a starved one-permit pool (BusyService, from §7), and spinning threads
// (HotLoopService), dumped with jcmd Thread.print -l (and jstack -l for criterion 1).
class ThreadDumpReportTest {

    private static final String BUSY = "dev.interview.jvm.m10.s07.BusyService";
    private static final Pattern OS_THREAD_ID = Pattern.compile("^\"cache-reader-1\" #\\d+ \\[(\\d+)\\]");

    @Test
    @DisplayName("Ex10.2 · (1) every thread of a real jcmd dump is read with name, state, nid and top frame;"
            + " no line is unknown")
    void readsEveryThreadOfARealDump(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(BusyService.class, List.of(), workDir)) {
            List<String> dump = threadPrint(service);
            var report = ThreadDumpReport.parse(dump.stream());

            long headers = dump.stream()
                    .filter(line -> line.startsWith("\"") && line.contains(" nid="))
                    .count();
            assertThat(report.threads()).hasSize((int) headers);
            assertThat(report.unknownLines()).isZero();
            var reader = report.thread("cache-reader-1").orElseThrow();
            assertThat(reader.state()).contains(Thread.State.BLOCKED);
            assertThat(reader.nid()).isEqualTo(osThreadId(dump));
            assertThat(reader.topFrame()).map(Frame::method).contains(BUSY + ".readCache");
            var vmThread = report.thread("VM Thread").orElseThrow();
            assertThat(vmThread.isJavaThread()).isFalse();
            assertThat(vmThread.state()).isEmpty();
            assertThat(vmThread.nid()).isPositive();
        }
    }

    @Test
    @DisplayName("Ex10.2 · (1) a jstack -l dump of the same JVM is read the same way, with no unknown line")
    void readsAJstackDump(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(BusyService.class, List.of(), workDir)) {
            var jcmd = ThreadDumpReport.parse(threadPrint(service).stream());
            var jstack = JdkTool.run("jstack", "-l", String.valueOf(service.pid()));
            var report = ThreadDumpReport.parse(jstack.lines().stream());

            assertThat(jstack.exitCode()).isZero();
            assertThat(report.unknownLines()).isZero();
            for (String name : List.of("request-0", "request-1", "cache-owner", "cache-reader-1", "notified-waiter")) {
                assertThat(report.thread(name).orElseThrow())
                        .as(name)
                        .usingRecursiveComparison()
                        .ignoringFields("cpuMillis")
                        .isEqualTo(jcmd.thread(name).orElseThrow());
            }
        }
    }

    @Test
    @DisplayName("Ex10.2 · (2) Java threads are grouped by state, and the counts add up to every Java thread")
    void groupsThreadsByState(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(BusyService.class, List.of(), workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());
            Map<Thread.State, List<String>> byState = report.byState();

            assertThat(byState.get(Thread.State.BLOCKED))
                    .containsExactlyInAnyOrder("cache-reader-1", "cache-reader-2", "cache-reader-3", "notified-waiter");
            assertThat(byState.get(Thread.State.WAITING))
                    .contains("request-1", "request-2", "request-3", "request-4", "request-5");
            assertThat(byState.get(Thread.State.RUNNABLE)).contains("request-0");
            assertThat(byState.get(Thread.State.TIMED_WAITING)).contains("cache-owner", "notifier", "main");
            long javaThreads =
                    report.threads().stream().filter(ThreadEntry::isJavaThread).count();
            assertThat(byState.values().stream().mapToInt(List::size).sum()).isEqualTo((int) javaThreads);
        }
    }

    @Test
    @DisplayName("Ex10.2 · (3) contention ranks the starved pool first (no owner), then the cache monitor with its"
            + " owner; a thread in wait() does not own the monitor it waits on")
    void ranksContention(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(BusyService.class, List.of(), workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());
            List<Contention> contention = report.contention();

            Contention pool = contention.get(0);
            assertThat(pool.lock().className()).isEqualTo("java.util.concurrent.Semaphore$NonfairSync");
            assertThat(pool.waiters())
                    .containsExactlyInAnyOrder("request-1", "request-2", "request-3", "request-4", "request-5");
            assertThat(pool.owner()).isEmpty();
            Contention cache = contention.get(1);
            assertThat(cache.lock().className()).isEqualTo(BUSY + "$PriceCache");
            assertThat(cache.waiters()).containsExactlyInAnyOrder("cache-reader-1", "cache-reader-2", "cache-reader-3");
            assertThat(cache.owner()).contains("cache-owner");
            Contention signal = contention.stream()
                    .filter(entry -> entry.waiters().contains("notified-waiter"))
                    .findFirst()
                    .orElseThrow();
            assertThat(signal.owner()).contains("notifier");
            assertThat(contention)
                    .extracting(entry -> entry.waiters().size())
                    .isSortedAccordingTo((a, b) -> Integer.compare(b, a));
        }
    }

    @Test
    @DisplayName("Ex10.2 · (3) with -l, the owner of a ReentrantLock others are parked on is named")
    void namesReentrantLockOwners(@TempDir Path workDir) throws Exception {
        try (var service = deadlocked("locks", workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());

            assertThat(report.contention())
                    .extracting(entry ->
                            entry.waiters().getFirst() + "->" + entry.owner().orElseThrow())
                    .containsExactlyInAnyOrder(
                            Deadlocks.LEDGER_1 + "->" + Deadlocks.LEDGER_2,
                            Deadlocks.LEDGER_2 + "->" + Deadlocks.LEDGER_1);
        }
    }

    @Test
    @DisplayName("Ex10.2 · (4) the wait-for graph finds the monitor deadlock the JVM reports, and no other")
    void findsTheMonitorDeadlock(@TempDir Path workDir) throws Exception {
        try (var service = deadlocked("monitors", workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());

            assertThat(report.reportedDeadlocks())
                    .containsExactly(Set.of(Deadlocks.TRANSFER_A_TO_B, Deadlocks.TRANSFER_B_TO_A));
            assertThat(report.deadlocks()).isEqualTo(report.reportedDeadlocks());
        }
    }

    @Test
    @DisplayName("Ex10.2 · (4) the wait-for graph finds the ReentrantLock deadlock the JVM reports in a -l dump,"
            + " and cannot without -l")
    void findsTheReentrantLockDeadlockOnlyWithOwners(@TempDir Path workDir) throws Exception {
        try (var service = deadlocked("locks", workDir)) {
            var withOwners = ThreadDumpReport.parse(threadPrint(service).stream());
            var withoutOwners = ThreadDumpReport.parse(JdkTool.jcmd(service.pid(), "Thread.print").lines().stream());

            Set<String> cycle = Set.of(Deadlocks.LEDGER_1, Deadlocks.LEDGER_2);
            assertThat(withOwners.reportedDeadlocks()).containsExactly(cycle);
            assertThat(withOwners.deadlocks()).isEqualTo(withOwners.reportedDeadlocks());
            // the JVM knows the owners and still reports the cycle; the text no longer names them
            assertThat(withoutOwners.reportedDeadlocks()).containsExactly(cycle);
            assertThat(withoutOwners.deadlocks()).isEmpty();
        }
    }

    @Test
    @DisplayName("Ex10.2 · (4) a busy service without a cycle has no deadlock, by the graph or by the JVM")
    void reportsNoDeadlockWithoutACycle(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(BusyService.class, List.of(), workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());

            assertThat(report.deadlocks()).isEmpty();
            assertThat(report.reportedDeadlocks()).isEmpty();
        }
    }

    @Test
    @DisplayName("Ex10.2 · (5) the stack shared by the most RUNNABLE threads comes first: the three spinning threads")
    void ranksHotStacks(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(HotLoopService.class, List.of(), workDir)) {
            var report = ThreadDumpReport.parse(threadPrint(service).stream());
            List<HotStack> hot = report.hotStacks(3, 5);

            assertThat(hot.getFirst().methods().getFirst())
                    .isEqualTo("dev.interview.jvm.m10.ex2.HotLoopService$PriceLoop.spin");
            assertThat(hot.getFirst().threads()).containsExactlyInAnyOrder("pricing-1", "pricing-2", "pricing-3");
            assertThat(hot).noneSatisfy(stack -> assertThat(stack.threads()).contains(HotLoopService.SETTLEMENT));
        }
    }

    @Test
    @DisplayName("Ex10.2 · (6) across three dumps, the spinning and the waiting threads are stuck; only the spinning"
            + " ones used CPU")
    void findsStuckThreadsAcrossDumps(@TempDir Path workDir) throws Exception {
        try (var service = RunningJvm.start(HotLoopService.class, List.of(), workDir)) {
            List<ThreadDumpReport> dumps = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                if (i > 0) {
                    TimeUnit.MILLISECONDS.sleep(500); // the behavior under test: time passes between dumps
                }
                dumps.add(ThreadDumpReport.parse(threadPrint(service).stream()));
            }
            List<StuckThread> stuck = ThreadDumpReport.stuck(dumps);

            List<StuckThread> pricers = stuck.stream()
                    .filter(thread -> thread.name().startsWith(HotLoopService.PRICER))
                    .toList();
            assertThat(pricers).hasSize(HotLoopService.PRICERS).allSatisfy(thread -> {
                assertThat(thread.state()).isEqualTo(Thread.State.RUNNABLE);
                assertThat(thread.method()).endsWith("PriceLoop.spin");
                assertThat(thread.cpuGrowthMillis().orElseThrow()).isPositive();
            });
            StuckThread settlement = stuck.stream()
                    .filter(thread -> thread.name().equals(HotLoopService.SETTLEMENT))
                    .findFirst()
                    .orElseThrow();
            assertThat(settlement.state()).isEqualTo(Thread.State.WAITING);
            double leastSpinning = pricers.stream()
                    .mapToDouble(thread -> thread.cpuGrowthMillis().orElseThrow())
                    .min()
                    .orElseThrow();
            assertThat(settlement.cpuGrowthMillis().orElseThrow()).isLessThan(leastSpinning);
        }
    }

    private static RunningJvm deadlocked(String kind, Path workDir) throws Exception {
        return RunningJvm.start(
                dev.interview.jvm.m10.s07.DeadlockedService.class, List.of("-Dm10.deadlock=" + kind), workDir);
    }

    private static List<String> threadPrint(RunningJvm service) throws Exception {
        var dump = JdkTool.jcmd(service.pid(), "Thread.print", "-l");
        assertThat(dump.exitCode()).isZero();
        return dump.lines();
    }

    private static long osThreadId(List<String> dump) {
        return dump.stream()
                .map(OS_THREAD_ID::matcher)
                .filter(Matcher::find)
                .mapToLong(match -> Long.parseLong(match.group(1)))
                .findFirst()
                .orElseThrow();
    }
}
