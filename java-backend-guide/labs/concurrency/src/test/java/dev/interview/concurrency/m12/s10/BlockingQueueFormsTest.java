package dev.interview.concurrency.m12.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BlockingQueueFormsTest {

    @Test
    @DisplayName("M12 §10 · the four forms on a full and on an empty queue: throw, special value, block, time out")
    void fourForms() throws InterruptedException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(1);
        // Empty: throw, special value.
        assertThatThrownBy(queue::remove).isInstanceOf(NoSuchElementException.class);
        assertThatThrownBy(queue::element).isInstanceOf(NoSuchElementException.class);
        assertThat(queue.poll()).isNull();
        assertThat(queue.peek()).isNull();
        assertThat(queue.poll(10, TimeUnit.MILLISECONDS)).isNull();

        // Full: throw, special value.
        assertThat(queue.add("a")).isTrue();
        assertThatThrownBy(() -> queue.add("b"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Queue full");
        assertThat(queue.offer("b")).isFalse();
        assertThat(queue.remainingCapacity()).isZero();
        assertThat(queue).containsExactly("a");
    }

    @Test
    @DisplayName("M12 §10 · put blocks on a full ArrayBlockingQueue and take on an empty one")
    void putAndTakeBlock() throws InterruptedException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(1);
        queue.put("first");
        Thread producer = Threads.startDaemon("producer", () -> putQuietly(queue, "second"));
        try {
            // Parked on the queue's notFull condition: WAITING, not BLOCKED (BLOCKED is for monitors only).
            ThreadStates.awaitState(producer, Thread.State.WAITING);
            assertThat(queue).containsExactly("first");
            assertThat(queue.take()).isEqualTo("first"); // frees a slot and signals the producer
            Threads.joinAll(Threads.DEFAULT_BOUND, producer);
            assertThat(queue).containsExactly("second");
        } finally {
            producer.interrupt();
        }

        queue.clear();
        AtomicReference<String> taken = new AtomicReference<>();
        Thread consumer = Threads.startDaemon("consumer", () -> taken.set(takeQuietly(queue)));
        try {
            ThreadStates.awaitState(consumer, Thread.State.WAITING);
            assertThat(taken.get()).isNull();
            queue.put("work");
            Threads.joinAll(Threads.DEFAULT_BOUND, consumer);
            assertThat(taken.get()).isEqualTo("work");
        } finally {
            consumer.interrupt();
        }
    }

    @Test
    @DisplayName("M12 §10 · offer with a timeout returns false within its bound when full")
    void timedOffer() throws InterruptedException {
        BlockingQueue<String> queue = new ArrayBlockingQueue<>(1);
        queue.put("first");

        long start = System.nanoTime();
        boolean accepted = queue.offer("second", 100, TimeUnit.MILLISECONDS);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(accepted).isFalse();
        assertThat(elapsedMillis).isGreaterThanOrEqualTo(100).isLessThan(2_000);
        assertThat(queue).containsExactly("first");
    }

    @Test
    @DisplayName("M12 §10 · LinkedBlockingQueue without a capacity reports Integer.MAX_VALUE remaining")
    void unboundedByDefault() {
        BlockingQueue<Integer> unbounded = new LinkedBlockingQueue<>();
        assertThat(unbounded.remainingCapacity()).isEqualTo(Integer.MAX_VALUE);
        for (int i = 0; i < 3; i++) {
            assertThat(unbounded.offer(i)).isTrue();
        }
        // The bound is there, just 2^31 - 1 elements away: offer keeps succeeding while the heap lasts.
        assertThat(unbounded.remainingCapacity()).isEqualTo(Integer.MAX_VALUE - 3);

        BlockingQueue<Integer> bounded = new LinkedBlockingQueue<>(2);
        assertThat(bounded.offer(1)).isTrue();
        assertThat(bounded.offer(2)).isTrue();
        assertThat(bounded.offer(3)).isFalse();
        assertThat(bounded.remainingCapacity()).isZero();
    }

    @Test
    @DisplayName("M12 §10 · a BlockingQueue rejects null elements")
    void rejectsNull() {
        for (BlockingQueue<String> queue :
                List.<BlockingQueue<String>>of(new ArrayBlockingQueue<>(2), new LinkedBlockingQueue<>())) {
            assertThatThrownBy(() -> queue.offer(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> queue.put(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> queue.add(null)).isInstanceOf(NullPointerException.class);
        }
    }

    @Test
    @DisplayName("M12 §10 · drainTo moves the available elements without blocking")
    void drainTo() {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(10);
        List<Integer> batch = new ArrayList<>();
        assertThat(queue.drainTo(batch)).isZero(); // empty: returns at once

        for (int i = 1; i <= 5; i++) {
            queue.offer(i);
        }
        assertThat(queue.drainTo(batch, 3)).isEqualTo(3);
        assertThat(batch).containsExactly(1, 2, 3);
        assertThat(queue.drainTo(batch)).isEqualTo(2);
        assertThat(batch).containsExactly(1, 2, 3, 4, 5);
        assertThat(queue).isEmpty();
        assertThatThrownBy(() -> queue.drainTo(queue)).isInstanceOf(IllegalArgumentException.class);
    }

    private static void putQuietly(BlockingQueue<String> queue, String value) {
        try {
            queue.put(value);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String takeQuietly(BlockingQueue<String> queue) {
        try {
            return queue.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
