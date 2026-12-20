package dev.interview.concurrency.m11.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

// Q11.12: two threads increment one shared counter 10,000 times each, three ways. The plain int loses updates on
// some runs and never exceeds 20,000; the synchronized and the AtomicInteger counters always end at 20,000.
public final class Q11_12 {

    static final int INCREMENTS = 10_000;

    private Q11_12() {}

    public static void main(String[] args) throws InterruptedException {
        Totals totals = countOnce();
        System.out.println("plain int: " + totals.plain());
        System.out.println("synchronized: " + totals.locked());
        System.out.println("AtomicInteger: " + totals.atomic());
    }

    public static Totals countOnce() throws InterruptedException {
        Counters counters = new Counters();
        twoThreads(() -> counters.plain++);
        twoThreads(counters::incrementLocked);
        twoThreads(counters.atomic::incrementAndGet);
        return new Totals(counters.plain, counters.lockedTotal(), counters.atomic.get());
    }

    public record Totals(int plain, int locked, int atomic) {}

    private static final class Counters {
        int plain;
        private int locked;
        final AtomicInteger atomic = new AtomicInteger();

        synchronized void incrementLocked() {
            locked++;
        }

        synchronized int lockedTotal() {
            return locked;
        }
    }

    // Starts two threads that each run the increment 10,000 times, released together by one latch, and joins both.
    private static void twoThreads(Runnable increment) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            threads.add(Thread.ofPlatform().start(() -> {
                awaitQuietly(go);
                for (int i = 0; i < INCREMENTS; i++) {
                    increment.run();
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
