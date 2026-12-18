package dev.interview.concurrency.m11.s07;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.LockSupport;

// Test helper for M11 §7: starts named daemon threads that run an action which may wait, and checks, with a bound,
// how many of them are in a given state. Which waiter notify() picks is unspecified, so the tests count states over
// the group instead of naming a thread.
final class Waiters {

    static final Duration BOUND = Duration.ofSeconds(5);

    private static final long POLL_NANOS = Duration.ofMillis(1).toNanos();

    @FunctionalInterface
    interface WaitingAction {
        void run() throws InterruptedException;
    }

    private Waiters() {}

    static List<Thread> start(int count, String prefix, WaitingAction action) {
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            threads.add(start(prefix + "-" + i, action));
        }
        return threads;
    }

    static Thread start(String name, WaitingAction action) {
        return Thread.ofPlatform().name(name).daemon(true).start(() -> {
            try {
                action.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
    }

    static long countIn(List<Thread> threads, Thread.State state) {
        return threads.stream().filter(t -> t.getState() == state).count();
    }

    // Polls until exactly `expected` threads of the group report `state`, or fails after BOUND.
    static void awaitCount(List<Thread> threads, Thread.State state, int expected) {
        long deadline = System.nanoTime() + BOUND.toNanos();
        while (countIn(threads, state) != expected) {
            if (System.nanoTime() - deadline > 0) {
                throw new IllegalStateException(
                        "expected " + expected + " threads " + state + ", found " + countIn(threads, state));
            }
            LockSupport.parkNanos(POLL_NANOS);
        }
    }

    static void assertAllFinish(List<Thread> threads) throws InterruptedException {
        for (Thread thread : threads) {
            assertThat(thread.join(BOUND)).as("%s finished", thread.getName()).isTrue();
        }
    }
}
