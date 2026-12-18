package dev.interview.concurrency.m11.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class GuardedBufferTest {

    private static final int PRODUCERS = 3;
    private static final int CONSUMERS = 3;
    private static final int ITEMS_EACH = 2_000;

    @Test
    @DisplayName("M11 §7 · take waits while the buffer is empty, put waits while it is full")
    void takeAndPut_waitOnTheirConditions() throws InterruptedException {
        GuardedBuffer<String> buffer = new GuardedBuffer<>(1);
        AtomicReference<String> taken = new AtomicReference<>();

        Thread consumer = Waiters.start("m11-s07-consumer", () -> taken.set(buffer.take()));
        ThreadStates.awaitState(consumer, Thread.State.WAITING);
        buffer.put("EUR");
        Waiters.assertAllFinish(List.of(consumer));
        assertThat(taken).hasValue("EUR");

        buffer.put("GBP"); // full now
        Thread producer = Waiters.start("m11-s07-producer", () -> buffer.put("USD"));
        ThreadStates.awaitState(producer, Thread.State.WAITING);
        assertThat(buffer.take()).isEqualTo("GBP");
        Waiters.assertAllFinish(List.of(producer));
        assertThat(buffer.size()).isEqualTo(1);
        assertThat(buffer.take()).isEqualTo("USD");
    }

    @RepeatedTest(20)
    @DisplayName("M11 §7 · a guarded bounded buffer never loses or duplicates items")
    void buffer_neverLosesOrDuplicates() throws InterruptedException {
        GuardedBuffer<Integer> buffer = new GuardedBuffer<>(4);
        List<Integer> received = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch start = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int p = 0; p < PRODUCERS; p++) {
            int base = p * 100_000;
            threads.add(Waiters.start("m11-s07-producer-" + p, () -> {
                start.await();
                for (int i = 0; i < ITEMS_EACH; i++) {
                    buffer.put(base + i);
                }
            }));
        }
        for (int c = 0; c < CONSUMERS; c++) {
            threads.add(Waiters.start("m11-s07-consumer-" + c, () -> {
                start.await();
                for (int i = 0; i < ITEMS_EACH; i++) {
                    received.add(buffer.take());
                }
            }));
        }

        start.countDown();
        Waiters.assertAllFinish(threads);

        List<Integer> expected = new ArrayList<>();
        for (int p = 0; p < PRODUCERS; p++) {
            for (int i = 0; i < ITEMS_EACH; i++) {
                expected.add(p * 100_000 + i);
            }
        }
        assertThat(received).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(buffer.size()).isZero();
    }
}
