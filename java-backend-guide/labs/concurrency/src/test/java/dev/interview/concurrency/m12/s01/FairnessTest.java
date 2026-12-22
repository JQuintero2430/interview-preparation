package dev.interview.concurrency.m12.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §1: a fair lock hands the lock to queued threads in arrival order, and the untimed tryLock() barges.
class FairnessTest {

    @RepeatedTest(10)
    @DisplayName("M12 §1 · a fair lock grants waiters in arrival order")
    void fairLockIsFifo() throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(true);
        List<String> order = new ArrayList<>(); // guarded by lock
        Thread[] waiters = new Thread[3];
        lock.lock();
        try {
            for (int i = 0; i < waiters.length; i++) {
                String name = "waiter-" + (i + 1);
                waiters[i] = Threads.startDaemon(name, () -> appendUnderLock(lock, order, name));
                awaitQueued(lock, waiters[i]); // the next waiter starts only once this one is queued
            }
            assertThat(lock.getQueueLength()).isEqualTo(3);
        } finally {
            lock.unlock();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, waiters);

        assertThat(order).containsExactly("waiter-1", "waiter-2", "waiter-3");
    }

    @Test
    @DisplayName("M12 §1 · the untimed tryLock barges on a fair lock while others wait; tryLock(0, SECONDS) does not")
    void untimedTryLockBarges() throws Exception {
        // One carrier thread, kept busy by a spinning virtual thread, so the queued virtual waiter cannot run
        // between the release and the two tryLock calls (BargingProbe). Without that, the outcome is a race.
        ChildJvm.Result result = ChildJvm.run(
                BargingProbe.class.getName(),
                List.of("-Djdk.virtualThreadScheduler.parallelism=1", "-Djdk.virtualThreadScheduler.maxPoolSize=1"),
                List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "waiter queued: true",
                        "lock free, waiter still queued: true",
                        "tryLock(0, SECONDS): false",
                        "tryLock(): true",
                        "waiter acquired after the barging thread: true");
    }

    private static void appendUnderLock(ReentrantLock lock, List<String> order, String name) {
        lock.lock();
        try {
            order.add(name);
        } finally {
            lock.unlock();
        }
    }

    private static void awaitQueued(ReentrantLock lock, Thread waiter) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!lock.hasQueuedThread(waiter)) {
            if (System.nanoTime() - deadline > 0) {
                throw new IllegalStateException(waiter.getName() + " never queued; it is " + waiter.getState());
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
    }
}
