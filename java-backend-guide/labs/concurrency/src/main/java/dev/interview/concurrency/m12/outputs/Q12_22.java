package dev.interview.concurrency.m12.outputs;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

// Q12.22: four threads put 10,000 distinct keys each into one shared map, released together by a barrier; then one
// thread counts how many of the 40,000 keys get() finds. A HashMap has a data race, so only a set of outcomes is
// permitted; a ConcurrentHashMap always keeps every key. Every thread is a daemon, so a thread stuck in a corrupted
// map cannot keep the JVM alive, and each wait is bounded.
public final class Q12_22 {

    private static final int THREADS = 4;
    private static final int KEYS_PER_THREAD = 10_000;
    private static final Duration BOUND = Duration.ofSeconds(10);

    private Q12_22() {}

    public static void main(String[] args) throws InterruptedException {
        System.out.println("HashMap: " + fill(new HashMap<>()));
        System.out.println("ConcurrentHashMap: " + fill(new ConcurrentHashMap<>()));
    }

    // Returns "size=<size()> found=<keys get() finds>", "exception <class>" or "unfinished".
    private static String fill(Map<Integer, Integer> map) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] writers = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            int first = t * KEYS_PER_THREAD;
            writers[t] = daemon(() -> {
                try {
                    start.await();
                    for (int key = first; key < first + KEYS_PER_THREAD; key++) {
                        map.put(key, key);
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });
        }
        if (!finished(writers)) {
            return "unfinished";
        }
        if (failure.get() != null) {
            return "exception " + failure.get().getClass().getName();
        }
        AtomicInteger found = new AtomicInteger();
        Thread reader = daemon(() -> {
            for (int key = 0; key < THREADS * KEYS_PER_THREAD; key++) {
                if (map.get(key) != null) {
                    found.incrementAndGet();
                }
            }
        });
        return finished(reader) ? "size=" + map.size() + " found=" + found.get() : "unfinished";
    }

    private static Thread daemon(Runnable action) {
        return Thread.ofPlatform().daemon().start(action);
    }

    // Uses join's own result: join(Duration) returns true as soon as the thread's state is TERMINATED, a moment at
    // which HotSpot may not yet have cleared what isAlive() reads, so an isAlive() check right after can be stale.
    private static boolean finished(Thread... threads) throws InterruptedException {
        long deadline = System.nanoTime() + BOUND.toNanos();
        for (Thread thread : threads) {
            long left = Math.max(0, deadline - System.nanoTime());
            if (!thread.join(Duration.ofNanos(left))) {
                return false;
            }
        }
        return true;
    }
}
