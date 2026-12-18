package dev.interview.concurrency.m11.s08;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M11 §8: invariants of correctly synchronized hand-offs through Thread.start, Thread.join, and an executor's submit
// and Future.get. The data are plain arrays, so each assertion holds only because of the edge named in the test.
// Repetitions show the invariant holding; they do not prove the guarantee, which comes from the JLS and the
// java.util.concurrent package documentation.
class EdgesTest {

    private static final int LENGTH = 100_000;

    @RepeatedTest(20)
    @DisplayName("M11 §8 · start() publishes writes made before it to the new thread")
    void start_publishesEarlierWrites() throws InterruptedException {
        int[] input = IntStream.rangeClosed(1, LENGTH).map(i -> 3 * i).toArray();
        long expected = 3L * LENGTH * (LENGTH + 1) / 2;

        assertThat(Edges.sumOnNewThread(input)).isEqualTo(expected);
    }

    @RepeatedTest(20)
    @DisplayName("M11 §8 · join() makes the thread's writes visible to the joiner")
    void join_makesTheThreadsWritesVisible() throws InterruptedException {
        int[] values = Edges.filledOnNewThread(LENGTH);

        assertThat(values).isEqualTo(IntStream.rangeClosed(1, LENGTH).toArray());
    }

    @RepeatedTest(20)
    @DisplayName("M11 §8 · an executor submit and Future.get carry writes across threads")
    void submitAndGet_carryWritesBothWays() throws InterruptedException, ExecutionException {
        int[] input = IntStream.rangeClosed(1, LENGTH).toArray();

        int[] output;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            output = Edges.doubledOnPool(pool, input);
        }

        assertThat(output)
                .isEqualTo(IntStream.rangeClosed(1, LENGTH).map(i -> 2 * i).toArray());
    }
}
