package dev.interview.concurrency.m11.ex3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Test helper for Exercise 11.3: runs the same call on n platform threads that a CyclicBarrier releases at the same
// moment, and returns each thread's result, waiting at most 10 s for each.
final class Together {

    private static final long BOUND_SECONDS = 10;

    private Together() {}

    static <V> List<V> call(int threads, Callable<V> call) throws Exception {
        CyclicBarrier start = new CyclicBarrier(threads);
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<V>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            List<V> results = new ArrayList<>();
            for (Future<V> future : futures) {
                results.add(future.get(BOUND_SECONDS, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
