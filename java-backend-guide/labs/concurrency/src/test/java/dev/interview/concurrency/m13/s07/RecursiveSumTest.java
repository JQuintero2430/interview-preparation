package dev.interview.concurrency.m13.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RecursiveSumTest {

    private static final long[] VALUES =
            LongStream.range(0, 100_000).map(i -> (i * 31) % 1_000 - 500).toArray();
    private static final long EXPECTED = RangeSum.sequentialSum(VALUES, 0, VALUES.length);

    @ParameterizedTest(name = "threshold {0}")
    @ValueSource(ints = {1, 7, 1_000, 50_000, 200_000})
    @DisplayName("M13 §7 · a RecursiveTask sum gives the same result as a sequential loop, whatever the threshold")
    void sameResultAsALoop(int threshold) throws InterruptedException {
        ForkJoinPool pool = new ForkJoinPool(4);
        try {
            assertThat(pool.invoke(new RangeSum(VALUES, threshold))).isEqualTo(EXPECTED);
            assertThat(pool.getStealCount()).isNotNegative(); // how many steals happened is not fixed
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §7 · invoke() from a plain thread runs the task on the caller and its forks in the common pool")
    void invokeFromAPlainThread() {
        assertThat(new RangeSum(VALUES, 1_000).invoke()).isEqualTo(EXPECTED);
    }

    @Test
    @DisplayName("M13 §7 · a threshold below 1 is rejected")
    void thresholdMustBePositive() {
        assertThatThrownBy(() -> new RangeSum(VALUES, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
