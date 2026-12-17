package dev.interview.concurrency.m11.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.function.Supplier;

// Test helper for M11 §5: runs one task on several platform threads released by one latch, so their work overlaps
// as much as the scheduler allows, and returns each thread's result once all have ended. It makes an overlap
// likely, never certain: the §5 tests that use it assert only what holds for every interleaving.
final class StartTogether {

    private static final Duration BOUND = Duration.ofSeconds(10);

    private StartTogether() {}

    static <T> List<T> run(int threads, Supplier<T> task) throws InterruptedException {
        CountDownLatch go = new CountDownLatch(1);
        List<T> results = new CopyOnWriteArrayList<>();
        List<Thread> workers = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            workers.add(Thread.ofPlatform().name("m11-s05-" + i).daemon(true).start(() -> {
                awaitQuietly(go);
                results.add(task.get());
            }));
        }
        go.countDown();
        for (Thread worker : workers) {
            assertThat(worker.join(BOUND)).as("%s ended", worker.getName()).isTrue();
        }
        assertThat(results).hasSize(threads);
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
