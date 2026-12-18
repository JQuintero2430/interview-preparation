package dev.interview.concurrency.m11.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GateTest {

    @Test
    @DisplayName("M11 §7 · opening the gate lets every waiting thread through")
    void open_releasesEveryWaiter() throws InterruptedException {
        Gate gate = new Gate();
        List<Thread> waiters = Waiters.start(3, "m11-s07-gate", gate::await);
        Waiters.awaitCount(waiters, Thread.State.WAITING, 3);

        gate.open();

        Waiters.assertAllFinish(waiters);
        gate.await(); // already open: returns at once
    }

    @Test
    @DisplayName("M11 §7 · a timed await reports TIMED_WAITING and returns true when the gate opens in time")
    void timedAwait_returnsTrueWhenOpened() throws InterruptedException {
        Gate gate = new Gate();
        AtomicBoolean passed = new AtomicBoolean();
        Thread waiter = Waiters.start("m11-s07-timed", () -> passed.set(gate.await(Duration.ofSeconds(30))));
        ThreadStates.awaitState(waiter, Thread.State.TIMED_WAITING);

        gate.open();

        Waiters.assertAllFinish(List.of(waiter));
        assertThat(passed).isTrue();
    }

    @Test
    @DisplayName("M11 §7 · a timed await returns false, not before its timeout, when the gate stays closed")
    void timedAwait_returnsFalseAfterTimeout() throws InterruptedException {
        Gate gate = new Gate();
        Duration timeout = Duration.ofMillis(50);

        long started = System.nanoTime();
        boolean passed = gate.await(timeout);
        long elapsed = System.nanoTime() - started;

        assertThat(passed).isFalse();
        assertThat(elapsed).isGreaterThanOrEqualTo(timeout.toNanos());
    }
}
