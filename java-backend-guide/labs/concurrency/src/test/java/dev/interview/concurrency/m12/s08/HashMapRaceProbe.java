package dev.interview.concurrency.m12.s08;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicReference;

// Child JVM main for HashMapRaceTest (R3/R4). Four threads put 10,000 distinct keys each into one shared map, then
// the main thread looks every key up. Prints exactly one outcome line:
//   outcome=complete size=<size()> found=<keys found by get>
//   outcome=exception type=<class of the first exception a worker threw>
//   outcome=unfinished   (a worker or the lookup did not end within the bound)
// Every thread is a daemon, so a thread stuck in a corrupted map cannot keep this JVM alive.
public final class HashMapRaceProbe {

    private static final int THREADS = 4;
    private static final int KEYS_PER_THREAD = 10_000;
    private static final Duration BOUND = Duration.ofSeconds(10);

    public static void main(String[] args) throws InterruptedException {
        Map<Integer, Integer> map = "concurrent".equals(args[0]) ? new ConcurrentHashMap<>() : new HashMap<>();
        System.out.println(run(map));
    }

    private static String run(Map<Integer, Integer> map) throws InterruptedException {
        CyclicBarrier start = new CyclicBarrier(THREADS);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread[] workers = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            int first = t * KEYS_PER_THREAD;
            workers[t] = daemon(() -> {
                try {
                    start.await();
                    for (int k = first; k < first + KEYS_PER_THREAD; k++) {
                        map.put(k, k);
                    }
                } catch (Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });
        }
        if (!joined(workers)) {
            return "outcome=unfinished";
        }
        if (failure.get() != null) {
            return "outcome=exception type=" + failure.get().getClass().getName();
        }
        int[] found = new int[1];
        Thread lookup = daemon(() -> {
            for (int k = 0; k < THREADS * KEYS_PER_THREAD; k++) {
                if (map.get(k) != null) {
                    found[0]++;
                }
            }
        });
        if (!joined(lookup)) {
            return "outcome=unfinished";
        }
        return "outcome=complete size=" + map.size() + " found=" + found[0];
    }

    private static Thread daemon(Runnable action) {
        return Thread.ofPlatform().daemon().start(action);
    }

    private static boolean joined(Thread... threads) throws InterruptedException {
        long deadline = System.nanoTime() + BOUND.toNanos();
        for (Thread thread : threads) {
            long left = deadline - System.nanoTime();
            if (left > 0) {
                thread.join(Duration.ofNanos(left));
            }
            if (thread.isAlive()) {
                return false;
            }
        }
        return true;
    }
}
