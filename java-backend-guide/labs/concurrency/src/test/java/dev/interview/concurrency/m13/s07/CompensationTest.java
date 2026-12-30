package dev.interview.concurrency.m13.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// Every test fills a small pool with blocked workers and then asks whether one more task can run. The counts are
// deterministic: a ForkJoinPool adds a thread beyond its parallelism only through compensation, so with every worker
// blocked the extra task runs if and only if the blocking call let the pool compensate.
class CompensationTest {

    private static final Duration BOUND = Pools.DEFAULT_BOUND;
    private static final Duration MAX_BLOCK = BlockingTask.MAX_BLOCK;

    @RepeatedTest(20)
    @DisplayName("M13 §7 · a worker blocked in a plain latch await is not replaced: the queued task waits")
    void plainBlockingIsInvisibleToThePool() throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        CountDownLatch release = new CountDownLatch(1);
        BlockingTask first = new BlockingTask(release);
        BlockingTask second = new BlockingTask(release);
        try {
            pool.execute(first);
            pool.execute(second);
            first.awaitStarted();
            second.awaitStarted();

            ForkJoinTask<String> queued = pool.submit(() -> "queued");

            assertThat(pool.getPoolSize()).isEqualTo(2);
            assertThat(queued.isDone()).isFalse(); // no thread is free to run it
            release.countDown();
            assertThat(queued.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo("queued");
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · a ManagedBlocker lets the pool add a compensating worker while a task blocks")
    void managedBlockerIsCompensated() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        assertQueuedTaskRunsWhileTwoWorkersBlock(() -> ManagedLatch.await(release, MAX_BLOCK), release::countDown);
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · CompletableFuture.join inside a pool is a managed block: the pool compensates")
    void completableFutureJoinIsCompensated() throws Exception {
        CompletableFuture<String> pending = new CompletableFuture<>();
        assertQueuedTaskRunsWhileTwoWorkersBlock(pending::join, () -> pending.complete("done"));
    }

    @RepeatedTest(20)
    @DisplayName(
            "M13 §7 · BlockingQueue.take (a Condition await) inside a pool is a managed block: the pool compensates")
    void conditionAwaitIsCompensated() throws Exception {
        LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>();
        assertQueuedTaskRunsWhileTwoWorkersBlock(queue::take, () -> queue.addAll(List.of("a", "b")));
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · a pool that has used its spare threads makes managedBlock throw RejectedExecutionException")
    void compensationIsBounded() throws Exception {
        ForkJoinPool pool = poolWithOneSpare(null);
        CountDownLatch release = new CountDownLatch(1);
        List<String> rejections = new CopyOnWriteArrayList<>();
        CountDownLatch rejected = new CountDownLatch(2);
        try {
            List<ForkJoinTask<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                tasks.add(pool.submit(() -> {
                    try {
                        return ManagedLatch.await(release, MAX_BLOCK);
                    } catch (RejectedExecutionException e) {
                        rejections.add(e.getMessage());
                        rejected.countDown();
                        throw e;
                    }
                }));
            }

            assertThat(rejected.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();
            // The first blocker got the only spare; the spare then ran the other two, and neither could be replaced.
            assertThat(rejections).containsOnly("Thread limit exceeded replacing blocked worker");
            release.countDown();
            for (ForkJoinTask<Boolean> task : tasks) {
                task.quietlyJoin();
            }
            assertThat(tasks).filteredOn(ForkJoinTask::isCompletedNormally).hasSize(1);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · with a saturate predicate the pool blocks without a spare instead of throwing")
    void saturatePredicateBlocksWithoutCompensating() throws Exception {
        ForkJoinPool pool = poolWithOneSpare(p -> true);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(3);
        CountDownLatch twoStarted = new CountDownLatch(2);
        try {
            List<ForkJoinTask<Boolean>> tasks = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                tasks.add(pool.submit(() -> {
                    started.countDown();
                    twoStarted.countDown();
                    return ManagedLatch.await(release, MAX_BLOCK);
                }));
            }
            assertThat(twoStarted.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();

            // The first blocker got the only spare, the spare took the second task and blocked without a replacement:
            // no thread is left to start the third task.
            assertThat(started.getCount()).isEqualTo(1);
            assertThat(tasks).noneMatch(ForkJoinTask::isCompletedAbnormally);
            release.countDown();
            for (ForkJoinTask<Boolean> task : tasks) {
                assertThat(task.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();
            }
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    // Parallelism 2, two tasks blocked in `blockingCall`, then a third task: it must complete while both still block,
    // which needs a thread beyond the two workers.
    private static void assertQueuedTaskRunsWhileTwoWorkersBlock(Callable<?> blockingCall, Runnable unblock)
            throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        CountDownLatch started = new CountDownLatch(2);
        try {
            List<ForkJoinTask<?>> blocked = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                blocked.add(pool.submit(() -> {
                    started.countDown();
                    return blockingCall.call();
                }));
            }
            assertThat(started.await(BOUND.toSeconds(), TimeUnit.SECONDS)).isTrue();

            ForkJoinTask<String> queued = pool.submit(() -> "queued");

            assertThat(queued.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo("queued");
            assertThat(blocked).noneMatch(ForkJoinTask::isDone);
            assertThat(pool.getPoolSize()).isGreaterThan(2);
        } finally {
            unblock.run();
            Pools.shutdownAndAwait(pool);
        }
    }

    // Parallelism 1 and a maximum pool size of 2: one spare thread at most.
    private static ForkJoinPool poolWithOneSpare(Predicate<? super ForkJoinPool> saturate) {
        return new ForkJoinPool(
                1,
                ForkJoinPool.defaultForkJoinWorkerThreadFactory,
                null,
                false,
                0,
                2,
                1,
                saturate,
                60,
                TimeUnit.SECONDS);
    }
}
