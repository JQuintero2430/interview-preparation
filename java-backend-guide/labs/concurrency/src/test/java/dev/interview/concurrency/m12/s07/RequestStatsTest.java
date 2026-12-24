package dev.interview.concurrency.m12.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class RequestStatsTest {

    @RepeatedTest(20)
    @DisplayName(
            "M12 §7 · RequestStats from 8 threads: every request counted, the sum and the maximum exact after join")
    void exactAfterJoin() throws InterruptedException {
        RequestStats stats = new RequestStats();
        AtomicInteger ids = new AtomicInteger();

        Threads.runConcurrently(8, () -> {
            int id = ids.getAndIncrement();
            for (int i = 1; i <= 1_000; i++) {
                stats.record(id * 1_000L + i);
            }
        });

        // Latencies 1 .. 8,000, each once: the sum is 8,000 × 8,001 / 2.
        assertThat(stats.snapshot()).isEqualTo(new RequestStats.Snapshot(8_000, 32_004_000, 8_000));
    }

    @Test
    @DisplayName("M12 §7 · RequestStats before any request reports zeros")
    void emptySnapshot() {
        assertThat(new RequestStats().snapshot()).isEqualTo(new RequestStats.Snapshot(0, 0, 0));
    }
}
