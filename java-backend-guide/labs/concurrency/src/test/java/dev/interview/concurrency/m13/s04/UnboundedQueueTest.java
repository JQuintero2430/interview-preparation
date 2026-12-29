package dev.interview.concurrency.m13.s04;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UnboundedQueueTest {

    @Test
    @DisplayName("M13 §4 · an unbounded queue accepts every task while the backlog grows")
    void acceptsEverything() throws InterruptedException {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(
                2, Thread.ofPlatform().name("unbounded-", 1).daemon().factory());
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            BlockingTask first = new BlockingTask(release);
            BlockingTask second = new BlockingTask(release);
            pool.execute(first);
            pool.execute(second);
            first.awaitStarted();
            second.awaitStarted();
            for (int i = 0; i < 10_000; i++) {
                pool.execute(ran::incrementAndGet); // never refused: no exception, no policy call, no signal
            }
            assertThat(pool.getQueue()).hasSize(10_000);
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(Integer.MAX_VALUE - 10_000);
            assertThat(pool.getPoolSize()).isEqualTo(2);
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ran).hasValue(10_000);
    }
}
