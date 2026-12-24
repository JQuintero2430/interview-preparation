package dev.interview.concurrency.m12.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class LongAdderTest {

    private static final int THREADS = 8;
    private static final int INCREMENTS = 10_000;

    @RepeatedTest(20)
    @DisplayName("M12 §7 · LongAdder counts every increment from many threads after they are joined")
    void countsEveryIncrement() throws InterruptedException {
        LongAdder adder = new LongAdder();

        Threads.runConcurrently(THREADS, () -> {
            for (int i = 0; i < INCREMENTS; i++) {
                adder.increment();
            }
        });

        assertThat(adder.sum()).isEqualTo(THREADS * INCREMENTS);
        assertThat(adder.sumThenReset()).isEqualTo(THREADS * INCREMENTS);
        assertThat(adder.sum()).isZero();
    }

    @Test
    @DisplayName("M12 §7 · LongAdder is a Number with identity equality, so two adders with the same sum differ")
    void identityEquality() {
        LongAdder first = new LongAdder();
        LongAdder second = new LongAdder();
        first.add(5);
        second.add(5);

        assertThat(first.sum()).isEqualTo(second.sum());
        assertThat(first).isNotEqualTo(second);
        assertThat(first.intValue()).isEqualTo(5);
        assertThat(first).hasToString("5");
    }

    @RepeatedTest(20)
    @DisplayName("M12 §7 · LongAccumulator keeps the maximum")
    void accumulatorKeepsTheMaximum() throws InterruptedException {
        LongAccumulator max = new LongAccumulator(Long::max, Long.MIN_VALUE);
        int[] next = {0};
        Object idLock = new Object();

        Threads.runConcurrently(THREADS, () -> {
            int id;
            synchronized (idLock) {
                id = next[0]++;
            }
            // Thread id writes id, id + 8, id + 16, ...: together the threads cover 0 .. 79,999 exactly once.
            for (long value = id; value < THREADS * INCREMENTS; value += THREADS) {
                max.accumulate(value);
            }
        });

        assertThat(max.get()).isEqualTo(THREADS * INCREMENTS - 1);
    }

    @Test
    @DisplayName("M12 §7 · LongAccumulator starts from its identity and getThenReset returns to it")
    void accumulatorIdentity() {
        LongAccumulator max = new LongAccumulator(Long::max, Long.MIN_VALUE);
        assertThat(max.get()).isEqualTo(Long.MIN_VALUE);

        max.accumulate(-7);
        max.accumulate(42);
        max.accumulate(3);

        assertThat(max.getThenReset()).isEqualTo(42);
        assertThat(max.get()).isEqualTo(Long.MIN_VALUE);
    }

    @Test
    @DisplayName("M12 §7 · new LongAdder() behaves as new LongAccumulator(Long::sum, 0)")
    void adderIsASumAccumulator() {
        LongAdder adder = new LongAdder();
        LongAccumulator sum = new LongAccumulator(Long::sum, 0L);
        for (long value : new long[] {3, -1, 10}) {
            adder.add(value);
            sum.accumulate(value);
        }

        assertThat(adder.sum()).isEqualTo(sum.get()).isEqualTo(12);
    }
}
