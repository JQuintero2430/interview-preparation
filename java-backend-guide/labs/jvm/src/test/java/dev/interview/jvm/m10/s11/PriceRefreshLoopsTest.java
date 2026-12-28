package dev.interview.jvm.m10.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import dev.interview.jvm.m10.s11.PriceRefreshLoops.PriceUpdate;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Q10.29: on an empty queue the poll() loop keeps using CPU time, while the timed-poll loop parks. Windows are defined
// by CPU time actually used (the spinner's own, or this thread's), never by a fixed sleep; waits are bounded polls.
class PriceRefreshLoopsTest {

    private static final long WINDOW_NANOS = TimeUnit.MILLISECONDS.toNanos(200);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();

    @BeforeEach
    void cpuTimeIsMeasured() {
        assumeTrue(mxBean.isThreadCpuTimeSupported() && mxBean.isThreadCpuTimeEnabled(), "no per-thread CPU time");
    }

    @Test
    @DisplayName("M10 §11 · Q10.29: the poll() loop keeps using CPU time while the queue is empty")
    void pollLoopSpinsOnEmptyQueue() throws Exception {
        var running = new AtomicBoolean(true);
        Thread refresher = Thread.ofPlatform()
                .name("price-refresh")
                .start(() -> PriceRefreshLoops.spinning(running::get, new ConcurrentLinkedQueue<>(), update -> {}));
        try {
            long start = cpu(refresher);
            assertThat(awaitUntil(() -> cpu(refresher) - start >= WINDOW_NANOS)).isTrue();
        } finally {
            running.set(false);
            refresher.join(TIMEOUT.toMillis()); // join(long) waits for isAlive() to be false (HOUSE-39)
        }
        assertThat(refresher.isAlive()).isFalse();
    }

    @Test
    @DisplayName("M10 §11 · Q10.29: the timed-poll loop applies updates, parks while empty and stops on `running`")
    void timedPollLoopParksOnEmptyQueue() throws Exception {
        var running = new AtomicBoolean(true);
        var updates = new LinkedBlockingQueue<PriceUpdate>();
        var applied = new LinkedBlockingQueue<PriceUpdate>();
        Thread refresher = Thread.ofPlatform().name("price-refresh").start(() -> {
            try {
                PriceRefreshLoops.parking(running::get, updates, applied::add);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            var update = new PriceUpdate("ACME", 1_234);
            updates.add(update);
            assertThat(applied.poll(TIMEOUT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(update);
            assertThat(awaitUntil(() -> refresher.getState() == Thread.State.TIMED_WAITING))
                    .isTrue();

            long before = cpu(refresher);
            burnOwnCpu(WINDOW_NANOS);
            long used = cpu(refresher) - before;

            assertThat(used).isLessThan(WINDOW_NANOS / 10);
        } finally {
            running.set(false);
            refresher.join(TIMEOUT.toMillis()); // join(long) waits for isAlive() to be false (HOUSE-39)
        }
        assertThat(refresher.isAlive()).isFalse();
    }

    private long cpu(Thread thread) {
        return mxBean.getThreadCpuTime(thread.threadId());
    }

    // A bounded poll of a condition: true as soon as it holds, false after TIMEOUT.
    private static boolean awaitUntil(BooleanSupplier condition) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() - deadline > 0) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        return true;
    }

    // The observation window: this thread spends `nanos` of its own CPU time, whatever the wall time.
    private void burnOwnCpu(long nanos) {
        long start = mxBean.getCurrentThreadCpuTime();
        AtomicLong sink = new AtomicLong();
        while (mxBean.getCurrentThreadCpuTime() - start < nanos) {
            for (int i = 0; i < 10_000; i++) {
                sink.addAndGet(i * 31L);
            }
        }
    }
}
