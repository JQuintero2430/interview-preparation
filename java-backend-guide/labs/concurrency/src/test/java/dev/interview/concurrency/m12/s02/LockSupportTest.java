package dev.interview.concurrency.m12.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §2: LockSupport's one permit per thread. park may return for no reason, so every park here sits in a loop that
// re-checks a volatile flag, the only form the Javadoc recommends; the assertions are bounds and states, not timings.
class LockSupportTest {

    private static final long ONE_MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final long FIVE_SECONDS = TimeUnit.SECONDS.toNanos(5);

    @Test
    @DisplayName("M12 §2 · unpark before park makes park return at once, and the next park waits again")
    void unparkBeforeParkIsRemembered() throws InterruptedException {
        Object blocker = new Object();
        AtomicLong firstParkNanos = new AtomicLong(-1);
        AtomicBoolean release = new AtomicBoolean();
        Thread parker = Threads.startDaemon("parker", () -> {
            Thread me = Thread.currentThread();
            LockSupport.unpark(me);
            LockSupport.unpark(me); // a second unpark adds nothing: there is at most one permit (Javadoc)
            long start = System.nanoTime();
            LockSupport.parkNanos(blocker, ONE_MINUTE); // consumes the permit and returns at once
            firstParkNanos.set(System.nanoTime() - start);
            while (!release.get()) {
                LockSupport.park(blocker); // no permit left: the thread parks until the test unparks it
            }
        });
        try {
            ThreadStates.awaitState(parker, Thread.State.WAITING);

            assertThat(firstParkNanos.get()).isBetween(0L, FIVE_SECONDS);
            assertThat(LockSupport.getBlocker(parker)).isSameAs(blocker);
        } finally {
            release.set(true);
            LockSupport.unpark(parker);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, parker);

        assertThat(LockSupport.getBlocker(parker)).isNull(); // park(blocker) clears it on the way out
    }

    @Test
    @DisplayName("M12 §2 · unpark wakes a parked thread, and a later unpark is not lost")
    void unparkWakesAParkedThread() throws InterruptedException {
        AtomicBoolean release = new AtomicBoolean();
        Thread parker = Threads.startDaemon("parker", () -> {
            while (!release.get()) {
                LockSupport.park(this);
            }
        });
        ThreadStates.awaitState(parker, Thread.State.WAITING);
        release.set(true); // volatile write before unpark: the woken thread's re-check sees it
        LockSupport.unpark(parker);

        Threads.joinAll(Threads.DEFAULT_BOUND, parker);
    }

    @Test
    @DisplayName("M12 §2 · park returns on interrupt without throwing and keeps the status")
    void parkReturnsOnInterrupt() throws InterruptedException {
        AtomicBoolean statusAfter = new AtomicBoolean();
        Thread parker = Threads.startDaemon("parker", () -> {
            while (!Thread.currentThread().isInterrupted()) {
                LockSupport.park(this); // no InterruptedException: park only returns
            }
            statusAfter.set(Thread.currentThread().isInterrupted());
        });
        ThreadStates.awaitState(parker, Thread.State.WAITING);
        parker.interrupt();
        Threads.joinAll(Threads.DEFAULT_BOUND, parker);

        assertThat(statusAfter).isTrue();
    }

    @Test
    @DisplayName("M12 §2 · in HotSpot, park on an interrupted thread returns at once, every time")
    void parkOnInterruptedThreadDoesNotWait() {
        Thread.currentThread().interrupt();
        try {
            long start = System.nanoTime();
            for (int i = 0; i < 3; i++) {
                LockSupport.parkNanos(this, ONE_MINUTE); // the status stays set, so the next park returns too
            }
            long elapsed = System.nanoTime() - start;

            assertThat(elapsed).isLessThan(FIVE_SECONDS);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // clear it, so the next test on this thread is not affected
        }
    }
}
