package dev.interview.concurrency.m12.s11;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class StagedTotalsTest {

    // Stage d, shard s: the sum of the amounts (d * 1,000 + k) for k = s, s + shards, ... below 1,000.
    private static long shardOfDay(int day, int shard, int shards) {
        long sum = 0;
        for (int k = shard; k < 1_000; k += shards) {
            sum += day * 1_000L + k;
        }
        return sum;
    }

    @RepeatedTest(20)
    @DisplayName("M12 §11 · StagedTotals combines every shard's partial into one total per stage, in stage order")
    void totalsPerStage() throws InterruptedException {
        int shards = 4;
        List<Long> totals =
                StagedTotals.compute(5, shards, (day, shard) -> shardOfDay(day, shard, shards), Duration.ofSeconds(5));
        // Day d: sum of d * 1,000 + k for k in 0..999 = d * 1,000,000 + 499,500.
        assertThat(totals).containsExactly(499_500L, 1_499_500L, 2_499_500L, 3_499_500L, 4_499_500L);
    }

    @Test
    @DisplayName("M12 §11 · StagedTotals fails within its bound when one shard throws, instead of hanging the others")
    void failingShardBreaksTheStage() {
        long start = System.nanoTime();
        assertThatThrownBy(() -> StagedTotals.compute(
                        3,
                        4,
                        (day, shard) -> {
                            if (day == 1 && shard == 2) {
                                throw new IllegalArgumentException("corrupt shard file");
                            }
                            return 1;
                        },
                        Duration.ofSeconds(2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("a shard failed")
                .cause()
                .hasMessage("corrupt shard file");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }
}
