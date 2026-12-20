package dev.interview.concurrency.m11.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

// Q11.15: two synchronized blocks that compile. One locks the object held in a field that the block itself replaces,
// so the next thread locks a different object and nothing is excluded; the other locks a private final object.
public final class Q11_15 {

    static final int CALLS = 10_000;

    private Q11_15() {}

    public static void main(String[] args) throws InterruptedException {
        Visits visits = new Visits();
        twoThreads(visits::recordWithFieldLock);
        twoThreads(visits::recordWithFinalLock);
        System.out.println("locked on the tally field: " + visits.tallyCount());
        System.out.println("locked on a final object: " + visits.guardedCount());
    }

    public record Tally(int count) {
        Tally plusOne() {
            return new Tally(count + 1);
        }
    }

    public static final class Visits {
        private Tally tally = new Tally(0);
        private final Object lock = new Object();
        private int guarded;

        public void recordWithFieldLock() {
            synchronized (tally) {
                tally = tally.plusOne();
            }
        }

        public void recordWithFinalLock() {
            synchronized (lock) {
                guarded++;
            }
        }

        public int tallyCount() { // read after the writers were joined
            return tally.count();
        }

        public int guardedCount() {
            synchronized (lock) {
                return guarded;
            }
        }
    }

    // Starts two threads that each call the action 10,000 times, released together by one latch, and joins both.
    static void twoThreads(Runnable action) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            threads.add(Thread.ofPlatform().start(() -> {
                awaitQuietly(go);
                for (int i = 0; i < CALLS; i++) {
                    action.run();
                }
            }));
        }
        go.countDown();
        for (Thread thread : threads) {
            thread.join();
        }
    }

    private static void awaitQuietly(CountDownLatch go) {
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
