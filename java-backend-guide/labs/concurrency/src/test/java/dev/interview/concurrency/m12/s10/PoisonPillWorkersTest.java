package dev.interview.concurrency.m12.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class PoisonPillWorkersTest {

    private static final int PRODUCERS = 4;
    private static final int PER_PRODUCER = 2_500;
    private static final int TOTAL = PRODUCERS * PER_PRODUCER;
    private static final String PILL = "STOP";

    @RepeatedTest(20)
    @DisplayName("M12 §10 · a producer–consumer pipeline with one poison pill per consumer processes every item exactly"
            + " once and stops")
    void everyItemOnceThenStop() throws InterruptedException {
        ConcurrentLinkedQueue<Integer> processed = new ConcurrentLinkedQueue<>();
        PoisonPillWorkers<Integer> workers = new PoisonPillWorkers<>(16, 3, processed::add);
        AtomicInteger producer = new AtomicInteger();

        Threads.runConcurrently(PRODUCERS, () -> {
            int p = producer.getAndIncrement();
            for (int i = 0; i < PER_PRODUCER; i++) {
                submit(workers, p * PER_PRODUCER + i);
            }
        });

        assertThat(workers.finish(Duration.ofSeconds(5))).isTrue();
        assertThat(new ArrayList<>(processed)).hasSize(TOTAL).doesNotHaveDuplicates();
        assertThat(processed).allMatch(v -> v >= 0 && v < TOTAL);
        assertThat(workers.failedCount()).isZero();
    }

    @Test
    @DisplayName("M12 §10 · an item whose handler throws is counted as failed and the consumers carry on")
    void failingItemDoesNotKillConsumer() throws InterruptedException {
        ConcurrentLinkedQueue<Integer> processed = new ConcurrentLinkedQueue<>();
        PoisonPillWorkers<Integer> workers = new PoisonPillWorkers<>(4, 2, item -> {
            if (item % 10 == 0) {
                throw new IllegalArgumentException("bad item " + item);
            }
            processed.add(item);
        });
        for (int i = 0; i < 100; i++) {
            workers.submit(i);
        }
        assertThat(workers.finish(Duration.ofSeconds(5))).isTrue();
        assertThat(workers.failedCount()).isEqualTo(10);
        assertThat(processed).hasSize(90);
    }

    @Test
    @DisplayName("M12 §10 · finish with a stuck consumer and a full queue returns false within its bound")
    void finishIsBoundedWhenTheQueueStaysFull() throws InterruptedException {
        CountDownLatch handling = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        PoisonPillWorkers<Integer> workers = new PoisonPillWorkers<>(2, 1, item -> {
            handling.countDown();
            awaitQuietly(release); // the consumer is stuck on its first item
        });
        workers.submit(0);
        assertThat(handling.await(5, TimeUnit.SECONDS)).isTrue();
        workers.submit(1);
        workers.submit(2); // the queue of 2 is full and nobody takes

        long start = System.nanoTime();
        boolean finished = workers.finish(Duration.ofMillis(200));
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(finished).isFalse();
        assertThat(elapsedMillis).isBetween(150L, 2_000L);

        release.countDown(); // the consumer recovers; a second finish now has room for its Stop
        assertThat(workers.finish(Duration.ofSeconds(5))).isTrue();
    }

    @Test
    @DisplayName("M12 §10 · fewer poison pills than consumers leaves a consumer waiting in take forever")
    void tooFewPills() throws InterruptedException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(8);
        List<Thread> consumers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            consumers.add(Threads.startDaemon("consumer-" + i, () -> consumeUntilPill(queue)));
        }
        try {
            queue.put("work");
            queue.put(PILL);
            queue.put(PILL); // two pills for three consumers

            // Two consumers end; the queue is then empty, so the third can only be parked in take.
            awaitEnded(consumers, 2);
            Thread survivor =
                    consumers.stream().filter(Thread::isAlive).findFirst().orElseThrow();
            ThreadStates.awaitState(survivor, Thread.State.WAITING);
            assertThat(queue).isEmpty();
        } finally {
            consumers.forEach(Thread::interrupt);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, consumers.toArray(Thread[]::new));
    }

    @Test
    @DisplayName("M12 §10 · a consumer killed by an exception leaves producers blocked on a full queue")
    void deadConsumerBlocksProducer() throws InterruptedException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(2);
        Thread consumer = Threads.startDaemon("consumer", () -> {
            try {
                String item = queue.take();
                throw new IllegalStateException("cannot parse " + item); // no catch: the thread dies
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        consumer.setUncaughtExceptionHandler((t, e) -> {}); // keep the expected stack trace out of the build log
        AtomicInteger put = new AtomicInteger();
        Thread producer = Threads.startDaemon("producer", () -> {
            try {
                for (int i = 0; i < 10; i++) {
                    queue.put("line-" + i);
                    put.incrementAndGet();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            Threads.joinAll(Threads.DEFAULT_BOUND, consumer);
            ThreadStates.awaitState(producer, Thread.State.WAITING);
            // One item went to the dead consumer, two fill the queue, and nobody will ever take again.
            assertThat(queue.remainingCapacity()).isZero();
            assertThat(put.get()).isEqualTo(3);
        } finally {
            producer.interrupt();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, producer);
    }

    private static void submit(PoisonPillWorkers<Integer> workers, int item) {
        try {
            workers.submit(item);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("producer interrupted", e);
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void consumeUntilPill(BlockingQueue<String> queue) {
        try {
            while (!PILL.equals(queue.take())) {
                // process the item
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitEnded(List<Thread> threads, int count) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (threads.stream().filter(t -> !t.isAlive()).count() < count) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("fewer than " + count + " consumers ended: " + threads);
            }
            LockSupport.parkNanos(1_000_000); // polling a state with a bound, not ordering threads
        }
    }
}
