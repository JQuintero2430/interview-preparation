package dev.interview.concurrency.m13.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// The "make execute() block" handler that circulates in blog posts, and the case it gets wrong (M13 §4). It is a
// test-side anti-pattern on purpose: the lab's back-pressure design is BoundedSubmitter.
class BlockingHandlerTrapTest {

    // Puts the rejected task into the pool's queue, waiting for space. It bypasses execute()'s checks entirely.
    private static final RejectedExecutionHandler PUT_BACK = (task, pool) -> {
        try {
            pool.getQueue().put(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    @Test
    @DisplayName("M13 §4 · a handler that puts the task back into the queue strands it once the pool has terminated")
    void strandsTaskAfterTermination() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, PUT_BACK);
        Pools.shutdownAndAwait(pool);
        AtomicInteger ran = new AtomicInteger();

        assertThatCode(() -> pool.execute(ran::incrementAndGet)).doesNotThrowAnyException();

        // The caller believes the task was accepted; it sits in the queue of a pool that has no thread left.
        assertThat(pool.isTerminated()).isTrue();
        assertThat(pool.getQueue()).hasSize(1);
        assertThat(pool.getPoolSize()).isZero();
        assertThat(ran).hasValue(0);
    }
}
