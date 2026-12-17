package dev.interview.concurrency.m11.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SleepJoinYieldTest {

    @Test
    @DisplayName("M11 §3 · sleep keeps the monitors the thread holds")
    void sleepKeepsMonitors() throws InterruptedException {
        Object lock = new Object();
        AtomicBoolean heldWhileSleeping = new AtomicBoolean();
        Thread sleeper = Thread.ofPlatform().name("sleeper").daemon(true).start(() -> {
            synchronized (lock) {
                heldWhileSleeping.set(Thread.holdsLock(lock));
                try {
                    Thread.sleep(Duration.ofHours(1));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        ThreadStates.awaitState(sleeper, Thread.State.TIMED_WAITING);
        Thread contender = Thread.ofPlatform().name("contender").daemon(true).start(() -> {
            synchronized (lock) {
                // entered only after the sleeper leaves its synchronized block
            }
        });
        try {
            ThreadStates.awaitState(contender, Thread.State.BLOCKED);
            assertThat(sleeper.getState()).isEqualTo(Thread.State.TIMED_WAITING);
            assertThat(heldWhileSleeping).isTrue();
        } finally {
            sleeper.interrupt();
            sleeper.join(Duration.ofSeconds(5));
            contender.join(Duration.ofSeconds(5));
        }
        assertThat(contender.getState()).isEqualTo(Thread.State.TERMINATED);
    }

    @Test
    @DisplayName("M11 §3 · yield keeps the monitors and the thread stays RUNNABLE")
    void yieldKeepsMonitors() throws InterruptedException {
        Object lock = new Object();
        AtomicBoolean stop = new AtomicBoolean();
        CountDownLatch holding = new CountDownLatch(1);
        Thread yielder = Thread.ofPlatform().name("yielder").daemon(true).start(() -> {
            synchronized (lock) {
                holding.countDown();
                while (!stop.get()) {
                    Thread.yield();
                }
            }
        });
        holding.await();
        Thread contender = Thread.ofPlatform().name("contender").daemon(true).start(() -> {
            synchronized (lock) {
                // entered only after the yielder stops
            }
        });
        try {
            ThreadStates.awaitState(contender, Thread.State.BLOCKED);
            assertThat(yielder.getState()).isEqualTo(Thread.State.RUNNABLE);
        } finally {
            stop.set(true);
            yielder.join(Duration.ofSeconds(5));
            contender.join(Duration.ofSeconds(5));
        }
        assertThat(contender.getState()).isEqualTo(Thread.State.TERMINATED);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §3 · join waits for termination and sees the thread's writes")
    void joinSeesWrites() throws InterruptedException {
        long[] values = LongStream.rangeClosed(1, 100_000).toArray();

        assertThat(SplitSum.sum(values)).isEqualTo(5_000_050_000L);
    }

    @Test
    @DisplayName("M11 §3 · join() on a thread that was never started returns at once")
    void joinOnUnstartedReturns() throws InterruptedException {
        Thread never = Thread.ofPlatform().unstarted(() -> {});

        never.join(); // does not wait: the thread is not alive

        assertThat(never.getState()).isEqualTo(Thread.State.NEW);
    }

    @Test
    @DisplayName("M11 §3 · join(Duration) rejects an unstarted thread and reports whether the thread ended")
    void joinWithDuration() throws InterruptedException {
        assertThatThrownBy(() -> Thread.ofPlatform().unstarted(() -> {}).join(Duration.ofMillis(1)))
                .isInstanceOf(IllegalThreadStateException.class)
                .hasMessage("Thread not started");

        CountDownLatch release = new CountDownLatch(1);
        Thread busy = Thread.ofPlatform().name("busy").daemon(true).start(() -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertThat(busy.join(Duration.ofMillis(20))).isFalse(); // timed out, the thread is still alive
        release.countDown();
        assertThat(busy.join(Duration.ofSeconds(5))).isTrue();
    }

    @Test
    @DisplayName("M11 §3 · sleep rejects a negative millis value; a negative Duration returns at once")
    void negativeSleep() throws InterruptedException {
        assertThatThrownBy(() -> Thread.sleep(-1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("timeout value is negative");

        Thread.sleep(Duration.ofMillis(-5)); // no-op
    }

    @Test
    @DisplayName("M11 §3 · sleep and join throw InterruptedException and clear the flag; yield does not")
    void interruptionOfSleepJoinYield() throws InterruptedException {
        AtomicReference<String> outcome = new AtomicReference<>();
        Thread worker = Thread.ofPlatform().name("worker").start(() -> {
            StringBuilder seen = new StringBuilder();
            Thread self = Thread.currentThread();
            self.interrupt();
            Thread.yield();
            seen.append("yield flag=").append(self.isInterrupted());
            try {
                Thread.sleep(Duration.ofHours(1));
            } catch (InterruptedException e) {
                seen.append(", sleep threw flag=").append(self.isInterrupted());
            }
            self.interrupt();
            try {
                Thread.ofPlatform().start(() -> {}).join();
                seen.append(", join returned");
            } catch (InterruptedException e) {
                seen.append(", join threw flag=").append(self.isInterrupted());
            }
            outcome.set(seen.toString());
        });

        worker.join(Duration.ofSeconds(5));

        assertThat(outcome).hasValue("yield flag=true, sleep threw flag=false, join threw flag=false");
    }
}
