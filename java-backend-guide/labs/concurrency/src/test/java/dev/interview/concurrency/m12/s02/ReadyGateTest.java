package dev.interview.concurrency.m12.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §2: a synchronizer built on AbstractQueuedSynchronizer in shared mode, and what its waiting threads look like.
class ReadyGateTest {

    @Test
    @DisplayName(
            "M12 §2 · threads waiting on an AQS gate are WAITING with the gate's Sync as blocker, and open lets all through")
    void openReleasesEveryWaiter() throws InterruptedException {
        ReadyGate gate = new ReadyGate();
        AtomicInteger passed = new AtomicInteger();
        Thread[] waiters = new Thread[3];
        for (int i = 0; i < waiters.length; i++) {
            waiters[i] = Threads.startDaemon("waiter-" + i, () -> {
                try {
                    gate.await();
                    passed.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        try {
            for (Thread waiter : waiters) {
                ThreadStates.awaitState(waiter, Thread.State.WAITING); // parked, never BLOCKED
                assertThat(LockSupport.getBlocker(waiter).getClass().getName())
                        .isEqualTo("dev.interview.concurrency.m12.s02.ReadyGate$Sync");
            }
            assertThat(passed).hasValue(0);
            gate.open();
            Threads.joinAll(Threads.DEFAULT_BOUND, waiters);
        } finally {
            for (Thread waiter : waiters) {
                waiter.interrupt();
            }
        }

        assertThat(passed).hasValue(3);
        assertThat(gate.isOpen()).isTrue();
        assertThat(gate.await(Duration.ZERO)).isTrue(); // once open, acquire succeeds at once
    }

    @Test
    @DisplayName("M12 §2 · a timed await on a closed AQS gate returns false within its bound")
    void timedAwaitGivesUp() throws InterruptedException {
        ReadyGate gate = new ReadyGate();
        long start = System.nanoTime();

        boolean passed = gate.await(Duration.ofMillis(100));

        long elapsed = System.nanoTime() - start;
        assertThat(passed).isFalse();
        assertThat(elapsed)
                .isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(100))
                .isLessThan(TimeUnit.SECONDS.toNanos(5));
    }

    @Test
    @DisplayName("M12 §2 · an interrupted await on an AQS gate throws InterruptedException")
    void interruptedAwaitThrows() throws InterruptedException {
        ReadyGate gate = new ReadyGate();
        AtomicReference<String> outcome = new AtomicReference<>();
        Thread waiter = Threads.startDaemon("waiter", () -> {
            try {
                gate.await();
                outcome.set("passed");
            } catch (InterruptedException e) {
                outcome.set("InterruptedException");
            }
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);
        waiter.interrupt();
        Threads.joinAll(Threads.DEFAULT_BOUND, waiter);

        assertThat(outcome).hasValue("InterruptedException");
        assertThat(gate.isOpen()).isFalse();
    }
}
