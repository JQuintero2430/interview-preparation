package dev.interview.concurrency.m12.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §2: a lock with two Conditions, one per kind of waiting thread.
class BatchCollectorTest {

    private static final Duration ONE_MINUTE = Duration.ofMinutes(1);

    @Test
    @DisplayName("M12 §2 · the flusher's wait ends as soon as a full batch is pending")
    void fullBatchWakesTheFlusher() throws InterruptedException {
        BatchCollector<String> collector = new BatchCollector<>(3, 6);
        AtomicReference<List<String>> batch = new AtomicReference<>();
        Thread flusher = Threads.startDaemon("flusher", () -> batch.set(nextBatch(collector, ONE_MINUTE)));
        ThreadStates.awaitState(flusher, Thread.State.TIMED_WAITING); // in awaitNanos on batchReady

        collector.add("a");
        collector.add("b");
        assertThat(flusher.getState()).isEqualTo(Thread.State.TIMED_WAITING); // two items: no signal yet
        collector.add("c");
        Threads.joinAll(Threads.DEFAULT_BOUND, flusher); // well before its one-minute limit

        assertThat(batch.get()).containsExactly("a", "b", "c");
        assertThat(collector.pending()).isZero();
    }

    @Test
    @DisplayName("M12 §2 · the flusher takes a partial batch once its time is up")
    void partialBatchAfterTimeout() throws InterruptedException {
        BatchCollector<String> collector = new BatchCollector<>(3, 6);
        collector.add("a");
        long start = System.nanoTime();

        List<String> batch = collector.nextBatch(Duration.ofMillis(100));

        long elapsed = System.nanoTime() - start;
        assertThat(batch).containsExactly("a");
        assertThat(elapsed)
                .isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(100))
                .isLessThan(TimeUnit.SECONDS.toNanos(5));
    }

    @Test
    @DisplayName("M12 §2 · producers wait while the buffer is full, and one flush lets every one of them continue")
    void fullBufferBlocksProducersUntilAFlush() throws InterruptedException {
        BatchCollector<Integer> collector = new BatchCollector<>(2, 2);
        collector.add(0);
        collector.add(1);
        Thread[] producers = new Thread[2];
        for (int i = 0; i < producers.length; i++) {
            int item = 10 + i;
            producers[i] = Threads.startDaemon("producer-" + i, () -> add(collector, item));
        }
        try {
            for (Thread producer : producers) {
                ThreadStates.awaitState(producer, Thread.State.WAITING); // in await on spaceFree
            }

            assertThat(collector.nextBatch(Duration.ZERO)).containsExactly(0, 1);
            Threads.joinAll(Threads.DEFAULT_BOUND, producers); // signalAll: both producers got a slot
        } finally {
            for (Thread producer : producers) {
                producer.interrupt();
            }
        }

        assertThat(collector.nextBatch(Duration.ZERO)).containsExactlyInAnyOrder(10, 11);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §2 · a two-condition batch collector delivers every item exactly once")
    void everyItemDeliveredExactlyOnce() throws InterruptedException {
        int producers = 4;
        int perProducer = 2_500;
        BatchCollector<String> collector = new BatchCollector<>(16, 32);
        List<String> delivered = new ArrayList<>(); // touched only by the flusher until it is joined
        ConcurrentLinkedQueue<String> produced = new ConcurrentLinkedQueue<>();
        Thread flusher = Threads.startDaemon("flusher", () -> {
            while (delivered.size() < producers * perProducer) {
                delivered.addAll(nextBatch(collector, Duration.ofMillis(10)));
            }
        });
        try {
            Threads.runConcurrently(producers, () -> {
                for (int i = 0; i < perProducer; i++) {
                    String item = Thread.currentThread().getName() + "-" + i;
                    add(collector, item);
                    produced.add(item);
                }
            });
            Threads.joinAll(Threads.DEFAULT_BOUND, flusher);
        } finally {
            flusher.interrupt();
        }

        assertThat(delivered).containsExactlyInAnyOrderElementsOf(produced); // none lost, none twice
        assertThat(collector.pending()).isZero();
    }

    private static <T> List<T> nextBatch(BatchCollector<T> collector, Duration wait) {
        try {
            return collector.nextBatch(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }

    private static <T> void add(BatchCollector<T> collector, T item) {
        try {
            collector.add(item);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
