package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BoundedPoolsTest {

    private static final TaskFailureListener IGNORE = (task, failure) -> {};

    @Test
    @DisplayName("M13 §3 · a bounded pool reaches its maximum, names its threads and rejects beyond queue and max")
    void boundedPoolUsesEveryNumber() throws Exception {
        ThreadPoolExecutor pool = BoundedPools.create("exports", 2, 3, 4, Duration.ofSeconds(30), IGNORE);
        CountDownLatch release = new CountDownLatch(1);
        try {
            BlockingTask[] tasks = new BlockingTask[7];
            for (int i = 0; i < tasks.length; i++) {
                tasks[i] = new BlockingTask(release);
                pool.execute(tasks[i]);
            }
            tasks[0].awaitStarted();
            tasks[1].awaitStarted();
            tasks[6].awaitStarted(); // the seventh task made the third thread

            assertThat(PoolSnapshot.of(pool)).isEqualTo(new PoolSnapshot(3, 3, 4, 3, 0));
            assertThat(tasks[0].threadName()).isEqualTo("exports-1");
            assertThat(tasks[6].threadName()).isEqualTo("exports-3");
            assertThat(pool.getQueue()).isInstanceOf(ArrayBlockingQueue.class);
            assertThatThrownBy(() -> pool.execute(() -> {})).isInstanceOf(RejectedExecutionException.class);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · a bounded pool refuses a queue capacity below 1")
    void refusesAnEmptyQueue() {
        assertThatThrownBy(() -> BoundedPools.create("none", 1, 2, 0, Duration.ofSeconds(1), IGNORE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("queue capacity of at least 1");
    }
}
