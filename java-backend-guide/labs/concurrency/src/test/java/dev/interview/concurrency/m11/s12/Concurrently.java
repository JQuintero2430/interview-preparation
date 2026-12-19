package dev.interview.concurrency.m11.s12;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntFunction;

// Test helper for M11 §12: runs one task per thread on daemon platform threads released by one latch, so their work
// overlaps as much as the scheduler allows, and returns every result once all threads have ended (bounded join). It
// makes an overlap likely, never certain: tests that use it assert an invariant or a permitted set, never a race.
final class Concurrently {

    private static final Duration BOUND = Duration.ofSeconds(20);

    private Concurrently() {}

    static <T> List<T> run(int threads, IntFunction<List<T>> task) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<T> results = new CopyOnWriteArrayList<>();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            int index = i;
            workers.add(Thread.ofPlatform().name("m11-s12-" + i).daemon(true).start(() -> {
                awaitQuietly(go);
                results.addAll(task.apply(index));
            }));
        }
        go.countDown();
        for (Thread worker : workers) {
            assertThat(worker.join(BOUND)).as("%s ended", worker.getName()).isTrue();
        }
        return results;
    }

    private static void awaitQuietly(CountDownLatch go) {
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
