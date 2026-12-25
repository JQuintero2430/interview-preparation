package dev.interview.concurrency.m12.s12;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadContentionTest {

    private static final long HOLD_MILLIS = 200;

    private final ThreadMXBean mx = ManagementFactory.getThreadMXBean();
    private final ContentionSampler sampler = ContentionSampler.platform();
    private boolean wasEnabled;

    @BeforeEach
    void enableMonitoring() {
        wasEnabled = sampler.enable();
    }

    @AfterEach
    void restoreMonitoring() {
        if (!wasEnabled) {
            sampler.disable();
        }
    }

    @Test
    @DisplayName("M12 §12 · a fresh JVM supports contention monitoring but has it off, and reports times as -1")
    void defaultsInAFreshJvm() throws Exception {
        ChildJvm.Result result = ChildJvm.run(ContentionDefaultsProbe.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsSubsequence("supported=true", "enabled=false", "blockedTime=-1", "waitedTime=-1");
    }

    @Test
    @DisplayName("M12 §12 · a thread blocked on a monitor shows the lock, its owner and its blocked time in ms")
    void blockedOnAMonitor() throws InterruptedException {
        Object ledgerLock = new LedgerLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("ledger-writer", () -> {
            synchronized (ledgerLock) {
                held.countDown();
                awaitQuietly(release);
            }
        });
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
        Thread contender = Threads.startDaemon("totals-reader", () -> {
            synchronized (ledgerLock) {
                Thread.onSpinWait();
            }
        });
        ThreadStates.awaitState(contender, Thread.State.BLOCKED);

        ThreadInfo whileBlocked = mx.getThreadInfo(contender.threadId());
        long start = System.nanoTime();
        holdFor(HOLD_MILLIS);
        release.countDown();
        Threads.joinAll(Duration.ofSeconds(5), holder, contender);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        ThreadInfo after = mx.getThreadInfo(contender.threadId());

        assertThat(whileBlocked.getThreadState()).isEqualTo(Thread.State.BLOCKED);
        assertThat(whileBlocked.getLockName()).startsWith(LedgerLock.class.getName() + "@");
        assertThat(whileBlocked.getLockOwnerName()).isEqualTo("ledger-writer");
        // The thread has ended, so getThreadInfo returns null: the statistics must be read while it is alive.
        assertThat(after).isNull();
        assertThat(whileBlocked.getBlockedCount()).isEqualTo(1);
        assertThat(whileBlocked.getBlockedTime()).isBetween(0L, elapsedMillis + 5_000);
    }

    @Test
    @DisplayName("M12 §12 · blocked time accumulates in milliseconds while the thread is still blocked")
    void blockedTimeIsInMillis() throws InterruptedException {
        Object ledgerLock = new LedgerLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch measured = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("ledger-writer", () -> {
            synchronized (ledgerLock) {
                held.countDown();
                awaitQuietly(release);
            }
        });
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
        AtomicReference<ThreadInfo> own = new AtomicReference<>();
        long start = System.nanoTime();
        Thread contender = Threads.startDaemon("totals-reader", () -> {
            synchronized (ledgerLock) {
                own.set(mx.getThreadInfo(Thread.currentThread().threadId()));
            }
            awaitQuietly(measured);
        });
        ThreadStates.awaitState(contender, Thread.State.BLOCKED);
        holdFor(HOLD_MILLIS);
        release.countDown();
        Threads.joinAll(Duration.ofSeconds(5), holder);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        ThreadStates.awaitState(contender, Thread.State.WAITING);
        measured.countDown();
        Threads.joinAll(Duration.ofSeconds(5), contender);

        // Read by the contender itself, after it got the monitor: one block, at least the hold, at most the wall time.
        assertThat(own.get().getBlockedCount()).isEqualTo(1);
        assertThat(own.get().getBlockedTime()).isBetween(HOLD_MILLIS / 2, elapsedMillis + 50);
    }

    @Test
    @DisplayName("M12 §12 · a thread waiting for a ReentrantLock is WAITING, counted as waited, never as blocked")
    void waitingForAnExplicitLock() throws InterruptedException {
        ReentrantLock ledgerLock = new ReentrantLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<ThreadInfo> beforeLock = new AtomicReference<>();
        AtomicReference<ThreadInfo> afterLock = new AtomicReference<>();
        Thread holder = Threads.startDaemon("ledger-writer", () -> {
            ledgerLock.lock();
            try {
                held.countDown();
                awaitQuietly(release);
            } finally {
                ledgerLock.unlock();
            }
        });
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
        Thread contender = Threads.startDaemon("totals-reader", () -> {
            beforeLock.set(mx.getThreadInfo(Thread.currentThread().threadId()));
            ledgerLock.lock();
            try {
                afterLock.set(mx.getThreadInfo(Thread.currentThread().threadId()));
            } finally {
                ledgerLock.unlock();
            }
        });
        ThreadStates.awaitState(contender, Thread.State.WAITING);
        ThreadInfo whileWaiting = mx.getThreadInfo(contender.threadId());
        release.countDown();
        Threads.joinAll(Duration.ofSeconds(5), holder, contender);

        assertThat(whileWaiting.getThreadState()).isEqualTo(Thread.State.WAITING);
        assertThat(whileWaiting.getLockName()).startsWith("java.util.concurrent.locks.ReentrantLock$NonfairSync@");
        assertThat(whileWaiting.getLockOwnerName()).isEqualTo("ledger-writer");
        assertThat(afterLock.get().getBlockedCount()).isEqualTo(beforeLock.get().getBlockedCount());
        assertThat(afterLock.get().getWaitedCount())
                .isGreaterThan(beforeLock.get().getWaitedCount());
        assertThat(afterLock.get().getWaitedTime()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("M12 §12 · two snapshots rank the thread that waited for a monitor first")
    void samplerRanksTheBlockedThread() throws InterruptedException {
        Object ledgerLock = new LedgerLock();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch sampled = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("ledger-writer", () -> {
            synchronized (ledgerLock) {
                held.countDown();
                awaitQuietly(release);
            }
        });
        assertThat(held.await(5, TimeUnit.SECONDS)).isTrue();
        Thread contender = Threads.startDaemon("totals-reader", () -> {
            awaitQuietly(sampled); // the first snapshot is taken before the block
            synchronized (ledgerLock) {
                Thread.onSpinWait();
            }
            awaitQuietly(finish); // stays alive until the second snapshot is taken
        });
        ThreadStates.awaitState(contender, Thread.State.WAITING);
        Map<Long, ThreadContention> before = sampler.snapshot();
        sampled.countDown();
        ThreadStates.awaitState(contender, Thread.State.BLOCKED);
        holdFor(HOLD_MILLIS);
        release.countDown();
        Threads.joinAll(Duration.ofSeconds(5), holder);
        ThreadStates.awaitState(contender, Thread.State.WAITING);
        Map<Long, ThreadContention> after = sampler.snapshot();
        finish.countDown();
        Threads.joinAll(Duration.ofSeconds(5), contender);

        List<ContentionSampler.Delta> hottest = ContentionSampler.hottest(before, after, 3);

        assertThat(hottest).first().satisfies(top -> {
            assertThat(top.thread()).isEqualTo("totals-reader");
            assertThat(top.blockedCount()).isEqualTo(1);
            assertThat(top.blockedMillis()).isGreaterThanOrEqualTo(HOLD_MILLIS / 2);
        });
    }

    private static void holdFor(long millis) {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < until) {
            Thread.onSpinWait();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // A named type, so the lock name in ThreadInfo is recognizable, as a real monitor's class would be.
    private static final class LedgerLock {}
}
