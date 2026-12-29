package dev.interview.concurrency.m13.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.s03.BoundedPools;
import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class PoolIsolationTest {

    private static final int FAST_TASKS = 100;
    private static final Duration KEEP_ALIVE = Duration.ofSeconds(60);

    @RepeatedTest(20)
    @DisplayName(
            "M13 §5 · two pools isolate a slow dependency: the fast pool keeps completing while the slow pool is saturated")
    void separatePoolsIsolateASlowDependency() throws InterruptedException {
        ThreadPoolExecutor partnerPool = BoundedPools.create("partner", 2, 2, 2, KEEP_ALIVE, (task, failure) -> {});
        ThreadPoolExecutor catalogPool =
                BoundedPools.create("catalog", 2, 2, FAST_TASKS, KEEP_ALIVE, (task, failure) -> {});
        CountDownLatch partnerAnswers = new CountDownLatch(1); // the slow dependency answers only when the test says so
        try {
            saturate(partnerPool, partnerAnswers);
            assertThatThrownBy(() -> partnerPool.execute(new BlockingTask(partnerAnswers)))
                    .isInstanceOf(RejectedExecutionException.class);

            CountDownLatch catalogDone = new CountDownLatch(FAST_TASKS);
            for (int i = 0; i < FAST_TASKS; i++) {
                catalogPool.execute(catalogDone::countDown);
            }

            assertThat(catalogDone.await(10, TimeUnit.SECONDS)).isTrue();
            // Every catalog task finished while every partner thread is still waiting on its dependency.
            assertThat(partnerPool.getActiveCount()).isEqualTo(2);
            assertThat(partnerPool.getQueue()).hasSize(2);
            assertThat(partnerPool.getCompletedTaskCount()).isZero();
        } finally {
            partnerAnswers.countDown();
            Pools.shutdownAndAwait(partnerPool);
            Pools.shutdownAndAwait(catalogPool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §5 · one shared pool: fast work queues behind the slow calls until they return")
    void sharedPoolStarvesTheFastWork() throws Exception {
        ThreadPoolExecutor shared = BoundedPools.create("shared", 2, 2, 50, KEEP_ALIVE, (task, failure) -> {});
        CountDownLatch partnerAnswers = new CountDownLatch(1);
        AtomicInteger catalogRuns = new AtomicInteger();
        try {
            List<BlockingTask> partnerCalls = startBlocked(shared, 2, partnerAnswers);
            Future<?> catalog = shared.submit(catalogRuns::incrementAndGet);

            // Both threads are inside the partner calls, so the catalog task cannot start until they return.
            assertThat(partnerCalls).allMatch(BlockingTask::hasStarted);
            assertThat(shared.getQueue()).hasSize(1);
            assertThat(catalog.isDone()).isFalse();
            assertThat(catalogRuns).hasValue(0);

            partnerAnswers.countDown();
            catalog.get(10, TimeUnit.SECONDS);
            assertThat(catalogRuns).hasValue(1);
        } finally {
            partnerAnswers.countDown();
            Pools.shutdownAndAwait(shared);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §5 · each pool's threads carry the pool's name, so a dump shows which workload is stuck")
    void threadsAreNamedPerPool() throws InterruptedException {
        ThreadPoolExecutor partnerPool = BoundedPools.create("partner", 2, 2, 2, KEEP_ALIVE, (task, failure) -> {});
        CountDownLatch partnerAnswers = new CountDownLatch(1);
        try {
            List<BlockingTask> calls = startBlocked(partnerPool, 2, partnerAnswers);
            assertThat(calls).extracting(BlockingTask::threadName).allMatch(name -> name.startsWith("partner-"));
        } finally {
            partnerAnswers.countDown();
            Pools.shutdownAndAwait(partnerPool);
        }
    }

    // Occupies every core thread with a blocked task, then fills the queue: the pool is saturated.
    private static void saturate(ThreadPoolExecutor pool, CountDownLatch release) throws InterruptedException {
        startBlocked(pool, pool.getMaximumPoolSize(), release);
        while (pool.getQueue().remainingCapacity() > 0) {
            pool.execute(new BlockingTask(release));
        }
    }

    private static List<BlockingTask> startBlocked(ThreadPoolExecutor pool, int count, CountDownLatch release)
            throws InterruptedException {
        List<BlockingTask> tasks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            BlockingTask task = new BlockingTask(release);
            pool.execute(task);
            tasks.add(task);
        }
        for (BlockingTask task : tasks) {
            task.awaitStarted();
        }
        return tasks;
    }
}
