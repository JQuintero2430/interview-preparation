package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class NonBlockingQueueTest {

    private static final int PER_PRODUCER = 10_000;

    @RepeatedTest(20)
    @DisplayName("M12 §9 · ConcurrentLinkedQueue loses no element under concurrent offer and poll")
    void queueLosesNothing() throws InterruptedException {
        ConcurrentLinkedQueue<Integer> queue = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Integer> consumed = new ConcurrentLinkedQueue<>();
        AtomicInteger role = new AtomicInteger();
        AtomicInteger remaining = new AtomicInteger(4 * PER_PRODUCER);

        // Threads 0-3 produce disjoint ranges; threads 4-7 poll until every element has been taken.
        Threads.runConcurrently(8, () -> {
            int r = role.getAndIncrement();
            if (r < 4) {
                for (int i = 0; i < PER_PRODUCER; i++) {
                    queue.offer(r * PER_PRODUCER + i);
                }
            } else {
                drain(queue, consumed, remaining);
            }
        });

        List<Integer> all = new ArrayList<>(consumed);
        assertThat(all).hasSize(4 * PER_PRODUCER).doesNotHaveDuplicates();
        assertThat(all).allMatch(v -> v >= 0 && v < 4 * PER_PRODUCER);
        assertThat(queue).isEmpty();
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · ConcurrentLinkedDeque used as a shared stack loses no element under push and pop")
    void dequeLosesNothing() throws InterruptedException {
        ConcurrentLinkedDeque<Integer> stack = new ConcurrentLinkedDeque<>();
        ConcurrentLinkedQueue<Integer> popped = new ConcurrentLinkedQueue<>();
        AtomicInteger worker = new AtomicInteger();

        // Each thread pushes its own range and pops as many elements as it pushed (not necessarily its own).
        Threads.runConcurrently(4, () -> {
            int w = worker.getAndIncrement();
            int taken = 0;
            for (int i = 0; i < PER_PRODUCER; i++) {
                stack.push(w * PER_PRODUCER + i);
                Integer top = stack.poll();
                if (top != null) {
                    popped.add(top);
                    taken++;
                }
            }
            for (Integer top; taken < PER_PRODUCER && (top = stack.pollLast()) != null; taken++) {
                popped.add(top);
            }
        });
        popped.addAll(stack);

        assertThat(new ArrayList<>(popped)).hasSize(4 * PER_PRODUCER).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("M12 §9 · ConcurrentLinkedQueue rejects null and keeps FIFO order for one producer")
    void nullAndOrder() {
        Queue<String> queue = new ConcurrentLinkedQueue<>();
        assertThatThrownBy(() -> queue.offer(null)).isInstanceOf(NullPointerException.class);

        queue.offer("a");
        queue.offer("b");
        queue.offer("c");
        assertThat(queue.poll()).isEqualTo("a");
        assertThat(queue.peek()).isEqualTo("b");
        assertThat(queue).hasSize(2);
        // poll on an empty queue returns null at once: nobody waits (blocking hand-offs are §10's).
        queue.clear();
        assertThat(queue.poll()).isNull();
    }

    private static void drain(Queue<Integer> queue, Queue<Integer> consumed, AtomicInteger remaining) {
        while (remaining.get() > 0) {
            Integer value = queue.poll();
            if (value != null) {
                consumed.add(value);
                remaining.decrementAndGet();
            } else {
                Thread.onSpinWait();
            }
        }
    }
}
