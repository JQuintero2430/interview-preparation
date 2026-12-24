package dev.interview.concurrency.m12.s10;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PriorityAndDelayQueueTest {

    private static final long HOUR = TimeUnit.HOURS.toNanos(1);

    @Test
    @DisplayName("M12 §10 · PriorityBlockingQueue take returns the smallest element first")
    void priorityOrder() throws InterruptedException {
        PriorityBlockingQueue<Integer> queue = new PriorityBlockingQueue<>();
        for (int value : new int[] {5, 1, 4, 2, 3}) {
            queue.put(value); // never blocks: the queue is unbounded
        }
        assertThat(queue.remainingCapacity()).isEqualTo(Integer.MAX_VALUE);

        List<Integer> taken = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            taken.add(queue.take());
        }
        assertThat(taken).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("M12 §10 · PriorityBlockingQueue drainTo removes in priority order while its iterator has no order")
    void priorityDrain() {
        PriorityBlockingQueue<Integer> queue = new PriorityBlockingQueue<>();
        for (int value : new int[] {5, 1, 4, 2, 3}) {
            queue.put(value);
        }
        List<Integer> iterated = new ArrayList<>(queue);
        assertThat(iterated).containsExactlyInAnyOrder(1, 2, 3, 4, 5); // the Javadoc promises no order here

        List<Integer> drained = new ArrayList<>();
        queue.drainTo(drained);
        assertThat(drained).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("M12 §10 · DelayQueue returns an element only after its delay")
    void delayQueueReReadsTheDelay() {
        AtomicLong clock = new AtomicLong();
        DelayQueue<RetryAt> queue = new DelayQueue<>();
        queue.put(RetryAt.after("m-2", 200, clock::get));
        queue.put(RetryAt.after("m-1", 100, clock::get));

        // Nothing has expired: poll ignores unexpired elements, but peek and size see them.
        assertThat(queue.poll()).isNull();
        assertThat(queue.peek().messageId()).isEqualTo("m-1");
        assertThat(queue.size()).isEqualTo(2);

        clock.set(100); // the queue asks getDelay again on every call
        assertThat(queue.poll().messageId()).isEqualTo("m-1");
        assertThat(queue.poll()).isNull();

        clock.set(250);
        assertThat(queue.poll().messageId()).isEqualTo("m-2");
        assertThat(queue).isEmpty();
    }

    @Test
    @DisplayName("M12 §10 · DelayQueue take waits at least the head's delay on the real clock")
    void takeWaitsForTheDelay() throws InterruptedException {
        DelayQueue<RetryAt> queue = new DelayQueue<>();
        long start = System.nanoTime();
        queue.put(RetryAt.after("m-1", TimeUnit.MILLISECONDS.toNanos(150), System::nanoTime));

        RetryAt taken = queue.take();
        long waited = System.nanoTime() - start;

        assertThat(taken.messageId()).isEqualTo("m-1");
        assertThat(waited).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(150));
        assertThat(waited).isLessThan(TimeUnit.SECONDS.toNanos(5));
    }

    @Test
    @DisplayName("M12 §10 · a waiting DelayQueue taker is woken by a new head that has already expired")
    void newEarlierHeadWakesTheTaker() throws InterruptedException {
        AtomicLong clock = new AtomicLong();
        DelayQueue<RetryAt> queue = new DelayQueue<>();
        queue.put(RetryAt.after("in-an-hour", HOUR, clock::get));
        AtomicReference<RetryAt> taken = new AtomicReference<>();
        Thread taker = Threads.startDaemon("retry-worker", () -> taken.set(take(queue)));
        try {
            // The leader waits a timed wait for the head's delay.
            ThreadStates.awaitState(taker, Thread.State.TIMED_WAITING);
            queue.put(new RetryAt("due-now", 0, clock::get)); // new head: put signals the waiting taker
            Threads.joinAll(Threads.DEFAULT_BOUND, taker);
            assertThat(taken.get().messageId()).isEqualTo("due-now");
            assertThat(queue.peek().messageId()).isEqualTo("in-an-hour");
        } finally {
            taker.interrupt();
        }
    }

    private static RetryAt take(DelayQueue<RetryAt> queue) {
        try {
            return queue.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }
}
