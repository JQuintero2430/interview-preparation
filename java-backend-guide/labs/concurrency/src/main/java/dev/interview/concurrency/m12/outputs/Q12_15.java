package dev.interview.concurrency.m12.outputs;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;

// Q12.15: updateAndGet may apply its function more than once per update, so a log line written inside the function
// can appear more often than the updates it describes. The value is always exact; the line count is only bounded
// below. Logging the returned value after the call gives exactly one line per update.
public final class Q12_15 {

    private static final int THREADS = 4;
    private static final int UPDATES_PER_THREAD = 1_000;

    private Q12_15() {}

    public static void main(String[] args) throws InterruptedException {
        AtomicInteger counter = new AtomicInteger();
        Queue<String> log = new ConcurrentLinkedQueue<>();
        runTogether(() -> counter.updateAndGet(current -> {
            log.add("incrementing " + current); // a side effect inside the update function
            return current + 1;
        }));
        System.out.println("inside the function: value " + counter.get() + ", log lines " + log.size());

        AtomicInteger fixedCounter = new AtomicInteger();
        Queue<String> fixedLog = new ConcurrentLinkedQueue<>();
        runTogether(() -> {
            int updated = fixedCounter.updateAndGet(current -> current + 1); // pure function
            fixedLog.add("incremented to " + updated); // the side effect, once, after the update
        });
        System.out.println("after the call: value " + fixedCounter.get() + ", log lines " + fixedLog.size());
    }

    // Starts the threads together through a barrier, so their updates overlap, and waits for all of them.
    private static void runTogether(Runnable update) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        Thread[] workers = new Thread[THREADS];
        for (int i = 0; i < THREADS; i++) {
            workers[i] = new Thread(() -> repeatAfter(start, update), "worker-" + i);
            workers[i].start();
        }
        for (Thread worker : workers) {
            worker.join();
        }
    }

    private static void repeatAfter(CyclicBarrier start, Runnable update) {
        try {
            start.await();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        for (int i = 0; i < UPDATES_PER_THREAD; i++) {
            update.run();
        }
    }
}
