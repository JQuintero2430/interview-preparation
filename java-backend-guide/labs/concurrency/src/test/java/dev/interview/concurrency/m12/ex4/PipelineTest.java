package dev.interview.concurrency.m12.ex4;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.AbstractQueuedSynchronizer;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Exercise 12.4: one test (or more) per acceptance criterion, each named "Ex12.4 · (k) …". A handler is held on a
// latch to stall the consumers, waits are checked with bounded polls (ThreadStates), producers run on daemon threads
// joined with a bound, and no test sleeps (M12 plan §1). Each test names its pipeline uniquely, so the consumer threads
// it looks for by name are its own.
class PipelineTest {

    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final AtomicInteger PIPELINES = new AtomicInteger();

    private final String name = "ex4-" + PIPELINES.incrementAndGet();
    private final ConcurrentLinkedQueue<Integer> handled = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Failure> failures = new ConcurrentLinkedQueue<>();
    private final CountDownLatch release = new CountDownLatch(1);

    private record Failure(Integer item, Exception cause) {}

    // (1) ------------------------------------------------------------------------------------------------------------

    @RepeatedTest(20)
    @DisplayName("Ex12.4 · (1) 4 producers × 2,500 items through a capacity of 16 to 3 consumers: each handled once")
    void everyItemIsConsumedExactlyOnce() throws InterruptedException {
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 16, 3), handled::add, this::record);
        assertThat(pipeline.awaitStarted(BOUND)).isTrue();

        List<Producer> producers = IntStream.range(0, 4)
                .mapToObj(p -> Producer.start("producer-" + p, accepted -> {
                    for (int n = p * 2_500; n < (p + 1) * 2_500; n++) {
                        pipeline.submit(n);
                        accepted.add(n);
                    }
                }))
                .toList();
        List<Integer> accepted = joinAll(producers);
        pipeline.shutdown();

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(accepted).hasSize(10_000);
        assertThat(sorted(handled)).isEqualTo(range(0, 10_000));
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(10_000, 0, 10_000, 0));
    }

    // (2) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.4 · (2) with the consumer stalled, producers wait once 4 items are queued and resume after")
    void producersWaitWhenFullAndResume() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), stalledOnce(inside), this::record);
        pipeline.submit(0);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue(); // the consumer holds item 0
        for (int n = 1; n <= 4; n++) {
            pipeline.submit(n); // fills the 4 slots without waiting
        }

        List<Producer> producers = IntStream.rangeClosed(5, 7)
                .mapToObj(n -> Producer.start("producer-" + n, accepted -> {
                    pipeline.submit(n);
                    accepted.add(n);
                }))
                .toList();
        producers.forEach(producer -> ThreadStates.awaitWaiting(producer.thread()));
        assertThat(pipeline.queued()).isEqualTo(4);
        assertThat(pipeline.metrics().accepted()).isEqualTo(5);

        release.countDown(); // the consumer continues
        assertThat(joinAll(producers)).containsExactlyInAnyOrder(5, 6, 7);
        pipeline.shutdown();
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(range(0, 8));
    }

    @Test
    @DisplayName("Ex12.4 · (2) offer with a timeout on a full pipeline returns false within its bound and is counted")
    void offerReturnsFalseWithinItsBound() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), stalledOnce(inside), this::record);
        pipeline.submit(0);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        for (int n = 1; n <= 4; n++) {
            assertThat(pipeline.offer(n, Duration.ZERO)).isTrue();
        }

        long start = System.nanoTime();
        boolean accepted = pipeline.offer(99, Duration.ofMillis(100));
        Duration waited = Duration.ofNanos(System.nanoTime() - start);

        assertThat(accepted).isFalse();
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(100)).isLessThan(Duration.ofSeconds(2));
        assertThat(pipeline.queued()).isEqualTo(4);
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(5, 1, 0, 0));
        release.countDown();
        pipeline.shutdown();
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(range(0, 5));
    }

    // (3) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.4 · (3) shutdown refuses new items, the consumers drain the queue, and every thread ends")
    void shutdownDrainsTheQueueThenEnds() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(2);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 8, 2), stalled(inside), this::record);
        for (int n = 0; n < 10; n++) {
            pipeline.submit(n);
        }
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue(); // 2 being handled, 8 queued

        pipeline.shutdown();
        assertThat(pipeline.isShutdown()).isTrue();
        assertThatThrownBy(() -> pipeline.submit(99))
                .isInstanceOf(PipelineClosedException.class)
                .hasMessage(name + " is shut down and accepts no more items");
        assertThat(pipeline.offer(99, Duration.ofMillis(10))).isFalse();
        assertThat(pipeline.awaitTermination(Duration.ofMillis(50))).isFalse(); // still stalled

        release.countDown();
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(range(0, 10));
        assertThat(liveConsumers()).isEmpty();
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(10, 2, 10, 0));
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.4 · (3) producers racing shutdown: every accepted item is handled once, the rest are refused")
    void producersRacingShutdown() throws InterruptedException {
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 8, 3), handled::add, this::record);
        CountDownLatch someAccepted = new CountDownLatch(200);
        List<Producer> producers = IntStream.range(0, 4)
                .mapToObj(p -> Producer.start("producer-" + p, accepted -> {
                    for (int n = p * 1_000_000; ; n++) {
                        pipeline.submit(n); // until PipelineClosedException
                        accepted.add(n);
                        someAccepted.countDown();
                    }
                }))
                .toList();
        assertThat(someAccepted.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        pipeline.shutdown();

        List<Integer> accepted = new ArrayList<>();
        for (Producer producer : producers) {
            Producer.Outcome outcome = producer.join(BOUND);
            assertThat(outcome.failure()).isInstanceOf(PipelineClosedException.class);
            accepted.addAll(outcome.accepted());
        }
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(sorted(accepted));
        assertThat(pipeline.metrics().accepted()).isEqualTo(accepted.size());
        assertThat(pipeline.metrics().rejected()).isEqualTo(4);
    }

    @Test
    @DisplayName("Ex12.4 · (3) a producer already waiting for space when shutdown is called is refused, not queued")
    void aWaitingProducerIsRefusedAfterShutdown() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 2, 1), stalledOnce(inside), this::record);
        pipeline.submit(0);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        pipeline.submit(1);
        pipeline.submit(2);
        Producer late = Producer.start("late-producer", accepted -> pipeline.submit(3));
        ThreadStates.awaitWaiting(late.thread());

        pipeline.shutdown();

        // Refused while the consumer is still held, so no slot has freed up: shutdown itself wakes the producer.
        assertThat(late.join(BOUND).failure()).isInstanceOf(PipelineClosedException.class);
        release.countDown();
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(range(0, 3));
    }

    @Test
    @DisplayName("Ex12.4 · (3) stop on a healthy pipeline finishes gracefully within its grace and returns nothing")
    void stopOnAHealthyPipelineReturnsNothing() throws InterruptedException {
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 16, 2), handled::add, this::record);
        for (int n = 0; n < 100; n++) {
            pipeline.submit(n);
        }

        assertThat(pipeline.stop(BOUND)).isEmpty();
        assertThat(liveConsumers()).isEmpty();
        assertThat(sorted(handled)).isEqualTo(range(0, 100));
    }

    // (4) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.4 · (4) shutdownNow interrupts the consumers, returns the queued items and leaves no thread")
    void shutdownNowReturnsTheUndrainedItems() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(2);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 8, 2), stalled(inside), this::record);
        for (int n = 0; n < 7; n++) {
            pipeline.submit(n);
        }
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue(); // 0 and 1 being handled

        List<Integer> undrained = pipeline.shutdownNow();

        assertThat(undrained).containsExactly(2, 3, 4, 5, 6);
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(liveConsumers()).isEmpty();
        assertThat(failures).extracting(Failure::item).containsExactlyInAnyOrder(0, 1);
        assertThat(failures).extracting(Failure::cause).allMatch(InterruptedException.class::isInstance);
        assertThat(handled).isEmpty();
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(7, 0, 0, 2));
    }

    @Test
    @DisplayName("Ex12.4 · (4) an item interrupted by shutdownNow reaches a reporter that waits (put), not lost")
    void anInterruptedItemReachesAWaitingReporter() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        BlockingQueue<Integer> deadLetters = new ArrayBlockingQueue<>(4);
        AtomicInteger reporterInterrupted = new AtomicInteger();
        FailureReporter<Integer> putReporter = (item, cause) -> {
            try {
                deadLetters.put(item); // lockInterruptibly: throws at once if the interrupt is still set
            } catch (InterruptedException e) {
                reporterInterrupted.incrementAndGet();
                Thread.currentThread().interrupt();
            }
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), stalled(inside), putReporter);
        pipeline.submit(0);
        pipeline.submit(1);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        assertThat(pipeline.shutdownNow()).containsExactly(1);

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(deadLetters).containsExactly(0);
        assertThat(reporterInterrupted.get()).isZero();
        assertThat(pipeline.metrics().failed()).isEqualTo(1);
    }

    @Test
    @DisplayName("Ex12.4 · (4) consumers that died from an Error: stop still hands back the queued items")
    void stopReturnsTheItemsOfDeadConsumers() throws InterruptedException {
        ItemHandler<Integer> crashing = item -> {
            if (item == 0) {
                throw new HandlerCrash();
            }
            handled.add(item);
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), crashing, this::record);
        for (int n = 0; n < 4; n++) {
            pipeline.submit(n);
        }

        assertThat(pipeline.stop(BOUND)).containsExactly(1, 2, 3);
        assertThat(liveConsumers()).isEmpty();
        assertThat(handled).isEmpty();
    }

    @Test
    @DisplayName("Ex12.4 · (4) a producer waiting for space when shutdownNow is called is refused, not left waiting")
    void aWaitingProducerIsRefusedAfterShutdownNow() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 1, 1), stalled(inside), this::record);
        pipeline.submit(0);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        pipeline.submit(1);
        Producer late = Producer.start("late-producer", accepted -> pipeline.submit(2));
        ThreadStates.awaitWaiting(late.thread());

        assertThat(pipeline.shutdownNow()).containsExactly(1);

        assertThat(late.join(BOUND).failure()).isInstanceOf(PipelineClosedException.class);
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
    }

    @Test
    @DisplayName("Ex12.4 · (4) a handler that swallows the interrupt still lets its consumer end after shutdownNow")
    void aHandlerThatSwallowsTheInterruptStillEnds() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        ItemHandler<Integer> swallowing = item -> {
            inside.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                // swallowed: the status is cleared and the handler returns normally
            }
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), swallowing, this::record);
        pipeline.submit(0);
        pipeline.submit(1);
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        assertThat(pipeline.shutdownNow()).containsExactly(1);

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(pipeline.metrics().processed()).isEqualTo(1);
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.4 · (4) shutdownNow mid-stream: handled + failed + returned is exactly what was accepted")
    void shutdownNowLosesNothing() throws InterruptedException {
        ItemHandler<Integer> slowish = item -> {
            for (int i = 0; i < 20; i++) {
                Thread.yield();
            }
            handled.add(item);
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 16, 3), slowish, this::record);
        CountDownLatch someAccepted = new CountDownLatch(500);
        List<Producer> producers = IntStream.range(0, 4)
                .mapToObj(p -> Producer.start("producer-" + p, accepted -> {
                    for (int n = p * 1_000_000; ; n++) {
                        pipeline.submit(n);
                        accepted.add(n);
                        someAccepted.countDown();
                    }
                }))
                .toList();
        assertThat(someAccepted.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        List<Integer> returned = pipeline.shutdownNow();

        List<Integer> accepted = new ArrayList<>();
        for (Producer producer : producers) {
            accepted.addAll(producer.join(BOUND).accepted());
        }
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        List<Integer> accountedFor = new ArrayList<>(handled);
        failures.forEach(failure -> accountedFor.add(failure.item()));
        accountedFor.addAll(returned);
        assertThat(sorted(accountedFor)).isEqualTo(sorted(accepted));
    }

    @Test
    @DisplayName("Ex12.4 · (4) stop falls back to shutdownNow when the grace passes and returns the leftovers")
    void stopFallsBackToShutdownNow() throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), stalled(inside), this::record);
        for (int n = 0; n < 4; n++) {
            pipeline.submit(n);
        }
        assertThat(inside.await(BOUND.toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        assertThat(pipeline.stop(Duration.ofMillis(200))).containsExactly(1, 2, 3);

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(failures).extracting(Failure::item).containsExactly(0);
    }

    // (5) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName("Ex12.4 · (5) a handler that throws on one item: it is reported and counted, and the consumer goes on")
    void aFailedItemIsReportedAndTheConsumerContinues() throws InterruptedException {
        IOException indexDown = new IOException("index unavailable");
        ItemHandler<Integer> failsOnThree = item -> {
            if (item == 3) {
                throw indexDown;
            }
            handled.add(item);
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), failsOnThree, this::record);
        for (int n = 0; n < 10; n++) {
            pipeline.submit(n);
        }
        pipeline.shutdown();

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(failures).containsExactly(new Failure(3, indexDown));
        assertThat(handled).containsExactly(0, 1, 2, 4, 5, 6, 7, 8, 9);
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(10, 0, 9, 1));
    }

    @RepeatedTest(20)
    @DisplayName("Ex12.4 · (5) every tenth of 1,000 items fails across 3 consumers: 900 handled, 100 reported")
    void failuresAcrossConsumersAddUp() throws InterruptedException {
        ItemHandler<Integer> failsEveryTenth = item -> {
            if (item % 10 == 0) {
                throw new IllegalArgumentException("bad document " + item);
            }
            handled.add(item);
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 16, 3), failsEveryTenth, this::record);
        for (int n = 0; n < 1_000; n++) {
            pipeline.submit(n);
        }
        pipeline.shutdown();

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(handled).hasSize(900).noneMatch(item -> item % 10 == 0);
        assertThat(failures).extracting(Failure::item).hasSize(100).allMatch(item -> item % 10 == 0);
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(1_000, 0, 900, 100));
    }

    @Test
    @DisplayName("Ex12.4 · (5) a reporter that throws does not end the consumer either")
    void aThrowingReporterDoesNotEndTheConsumer() throws InterruptedException {
        ItemHandler<Integer> failsOnZero = item -> {
            if (item == 0) {
                throw new IllegalStateException("bad document");
            }
            handled.add(item);
        };
        FailureReporter<Integer> brokenReporter = (item, cause) -> {
            throw new IllegalStateException("dead-letter table unavailable");
        };
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 4, 1), failsOnZero, brokenReporter);
        for (int n = 0; n < 5; n++) {
            pipeline.submit(n);
        }
        pipeline.shutdown();

        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(handled).containsExactly(1, 2, 3, 4);
        assertThat(pipeline.metrics()).isEqualTo(new PipelineMetrics.Snapshot(5, 0, 4, 1));
    }

    // (6) ------------------------------------------------------------------------------------------------------------

    @Test
    @DisplayName(
            "Ex12.4 · (6) awaitStarted reports all 4 consumers running, parked in take, before anything is produced")
    void producersCanWaitForTheConsumersToStart() throws InterruptedException {
        Pipeline<Integer> pipeline = Pipeline.start(new PipelineSpec(name, 16, 4), handled::add, this::record);

        assertThat(pipeline.awaitStarted(BOUND)).isTrue();
        List<Thread> consumers = liveConsumers();
        assertThat(consumers).hasSize(4);
        for (Thread consumer : consumers) {
            ThreadStates.awaitState(consumer, Thread.State.WAITING); // parked in the queue's notEmpty condition (§2)
            assertThat(LockSupport.getBlocker(consumer)).isInstanceOf(AbstractQueuedSynchronizer.ConditionObject.class);
        }

        for (int n = 0; n < 100; n++) {
            pipeline.submit(n);
        }
        pipeline.shutdown();
        assertThat(pipeline.awaitTermination(BOUND)).isTrue();
        assertThat(sorted(handled)).isEqualTo(range(0, 100));
    }

    // helpers --------------------------------------------------------------------------------------------------------

    // An Error that kills the consumer thread; no stack trace, so the default handler prints one line.
    private static final class HandlerCrash extends Error {
        HandlerCrash() {
            super("simulated crash", null, false, false);
        }
    }

    private void record(Integer item, Exception cause) {
        failures.add(new Failure(item, cause));
    }

    // Holds every item until release, counting down inside as each one arrives; records it once released.
    private ItemHandler<Integer> stalled(CountDownLatch inside) {
        return item -> {
            inside.countDown();
            release.await();
            handled.add(item);
        };
    }

    // Holds only item 0 until release.
    private ItemHandler<Integer> stalledOnce(CountDownLatch inside) {
        return item -> {
            if (item == 0) {
                inside.countDown();
                release.await();
            }
            handled.add(item);
        };
    }

    private List<Thread> liveConsumers() {
        String prefix = name + "-consumer-";
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().startsWith(prefix))
                .toList();
    }

    private static List<Integer> joinAll(List<Producer> producers) throws InterruptedException {
        List<Integer> accepted = new ArrayList<>();
        for (Producer producer : producers) {
            Producer.Outcome outcome = producer.join(BOUND);
            assertThat(outcome.failure()).isNull();
            accepted.addAll(outcome.accepted());
        }
        return accepted;
    }

    private static List<Integer> sorted(Collection<Integer> items) {
        return items.stream().sorted().toList();
    }

    private static List<Integer> range(int from, int to) {
        return IntStream.range(from, to).boxed().toList();
    }
}
