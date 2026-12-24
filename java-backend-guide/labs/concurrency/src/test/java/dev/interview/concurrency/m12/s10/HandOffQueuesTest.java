package dev.interview.concurrency.m12.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.LinkedTransferQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HandOffQueuesTest {

    @Test
    @DisplayName("M12 §10 · a SynchronousQueue offer without a waiting taker returns false, and put waits for a taker")
    void synchronousQueue() throws InterruptedException {
        SynchronousQueue<String> queue = new SynchronousQueue<>();
        assertThat(queue.offer("nobody-waits")).isFalse();
        assertThat(queue.remainingCapacity()).isZero();

        Thread producer = Threads.startDaemon("producer", () -> put(queue, "job-1"));
        try {
            ThreadStates.awaitState(producer, Thread.State.WAITING);
            // A producer is waiting, yet the queue holds nothing it will show.
            assertThat(queue.size()).isZero();
            assertThat(queue.isEmpty()).isTrue();
            assertThat(queue.peek()).isNull();
            assertThat(queue.contains("job-1")).isFalse();

            assertThat(queue.poll(5, TimeUnit.SECONDS)).isEqualTo("job-1"); // the hand-off
            Threads.joinAll(Threads.DEFAULT_BOUND, producer);
        } finally {
            producer.interrupt();
        }
    }

    @Test
    @DisplayName("M12 §10 · a SynchronousQueue offer succeeds when a taker is already waiting")
    void offerToWaitingTaker() throws InterruptedException {
        SynchronousQueue<String> queue = new SynchronousQueue<>();
        AtomicReference<String> taken = new AtomicReference<>();
        Thread consumer = Threads.startDaemon("consumer", () -> taken.set(take(queue)));
        try {
            ThreadStates.awaitState(consumer, Thread.State.WAITING);
            assertThat(queue.offer("job-1", 5, TimeUnit.SECONDS)).isTrue();
            Threads.joinAll(Threads.DEFAULT_BOUND, consumer);
            assertThat(taken.get()).isEqualTo("job-1");
        } finally {
            consumer.interrupt();
        }
    }

    @Test
    @DisplayName("M12 §10 · LinkedTransferQueue.transfer waits for a consumer, while put does not")
    void transferWaitsForConsumer() throws InterruptedException {
        LinkedTransferQueue<String> queue = new LinkedTransferQueue<>();
        queue.put("queued"); // unbounded: put never waits
        assertThat(queue.tryTransfer("no-consumer")).isFalse(); // not enqueued either
        assertThat(queue).containsExactly("queued");

        Thread producer = Threads.startDaemon("producer", () -> transfer(queue, "handed-over"));
        try {
            ThreadStates.awaitState(producer, Thread.State.WAITING);
            assertThat(queue.take()).isEqualTo("queued");
            assertThat(queue.take()).isEqualTo("handed-over");
            Threads.joinAll(Threads.DEFAULT_BOUND, producer);
        } finally {
            producer.interrupt();
        }
    }

    private static void put(SynchronousQueue<String> queue, String value) {
        try {
            queue.put(value);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void transfer(LinkedTransferQueue<String> queue, String value) {
        try {
            queue.transfer(value);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String take(SynchronousQueue<String> queue) {
        try {
            return queue.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
