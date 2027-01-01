package dev.interview.concurrency.m13.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.s04.SheddingPolicy;
import dev.interview.concurrency.m13.s12.ThreadsByPool;
import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Claims of the M13 question bank (Q13.01 to Q13.28). Output questions run their Q13_mm main in a child JVM, so the
// output is that of a real program, with standard error merged into it: a stack trace printed by the JVM's default
// handling would appear among the lines and fail the exact assertion.
class Q13OutputsTest {

    @Test
    @DisplayName(
            "Q13.02 · submit keeps the exception in the Future; execute sends it to the handler and replaces the worker")
    void q13_02() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_02.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "submit: get() threw ExecutionException, cause java.lang.IllegalStateException: from submit",
                        "submit: state FAILED, next task on orders-1",
                        "handler on orders-1: java.lang.IllegalStateException: from execute",
                        "execute: next task on orders-2");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.05 · cancel(true) on a task that ignores interruption: cancelled at once, the task runs on")
    void q13_05() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_05.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "cancel(true) returned true",
                        "isCancelled=true isDone=true state=CANCELLED",
                        "task still running: true, interrupts seen: 1",
                        "get() threw java.util.concurrent.CancellationException",
                        "cancel(true) again returned false",
                        "after the task returned: state=CANCELLED",
                        "next task on worker-1, interrupted=false");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.07 · core 2, max 4, queue 2: threads, then queue, then threads to max, then the 7th is rejected")
    void q13_07() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_07.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "task 1: threads=1 queued=0",
                        "task 2: threads=2 queued=0",
                        "task 3: threads=2 queued=1",
                        "task 4: threads=2 queued=2",
                        "task 5: threads=3 queued=2",
                        "task 6: threads=4 queued=2",
                        "task 7: rejected [Running, pool size = 4, active threads = 4, queued tasks = 2, completed"
                                + " tasks = 0]",
                        "running: task 1 on bounded-1, task 2 on bounded-2, task 5 on bounded-3, task 6 on bounded-4",
                        "after shutdown: completed=6 largest=4");
    }

    @Test
    @DisplayName("Q13.03 · unconfigurableExecutorService and newSingleThreadScheduledExecutor hide the pool class")
    void q13_03_wrappersHideThePool() throws Exception {
        ThreadPoolExecutor inner = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        ExecutorService wrapped = Executors.unconfigurableExecutorService(inner);
        ScheduledExecutorService single = Executors.newSingleThreadScheduledExecutor();
        ScheduledExecutorService scheduled = Executors.newScheduledThreadPool(1);
        try {
            assertThat(wrapped).isNotInstanceOf(ThreadPoolExecutor.class);
            assertThat(single).isNotInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(scheduled).isInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(wrapped.submit(() -> "ran").get(10, TimeUnit.SECONDS)).isEqualTo("ran");
            wrapped.shutdown(); // the wrapper forwards the lifecycle to the pool it hides
            assertThat(inner.isShutdown()).isTrue();
        } finally {
            Pools.shutdownAndAwait(inner);
            Pools.shutdownAndAwait(single);
            Pools.shutdownAndAwait(scheduled);
        }
    }

    @Test
    @DisplayName("Q13.04 · awaitTermination without a prior shutdown waits out its timeout and returns false")
    void q13_04_awaitTerminationWithoutShutdown() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            pool.submit(() -> "done").get(10, TimeUnit.SECONDS);

            assertThat(pool.awaitTermination(100, TimeUnit.MILLISECONDS)).isFalse();
            assertThat(pool.isShutdown()).isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("Q13.06 · below core, execute starts a new thread even though an existing worker is idle")
    void q13_06_belowCoreStartsAThreadEvenWhenOneIsIdle() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        try {
            pool.submit(() -> "first").get(10, TimeUnit.SECONDS); // the only worker is now idle (or about to be)
            assertThat(pool.getPoolSize()).isEqualTo(1);

            pool.submit(() -> "second").get(10, TimeUnit.SECONDS);

            assertThat(pool.getPoolSize()).isEqualTo(2);
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · core 1, max 50 and an unbounded queue: one task runs, the other nine wait in the queue")
    void q13_08_reviewedPoolRunsOneTaskAtATime() throws Exception {
        ThreadPoolExecutor pool = Q13_08.reportPool();
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            tasks.getFirst().awaitStarted();

            assertThat(pool.getPoolSize()).isEqualTo(1);
            assertThat(pool.getLargestPoolSize()).isEqualTo(1);
            assertThat(pool.getActiveCount()).isEqualTo(1);
            assertThat(pool.getQueue()).hasSize(9);
            assertThat(tasks.subList(1, 10)).noneMatch(BlockingTask::hasStarted);
        } finally {
            tasks.getFirst().release(); // the tasks share one latch
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(10);
        assertThat(pool.getLargestPoolSize()).isEqualTo(1);
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · fix 1: core = max = 10 with a bounded queue runs the same burst on 10 threads at once")
    void q13_08_fixedPoolRunsTheBurstInParallel() throws Exception {
        ThreadPoolExecutor pool = Q13_08.fixedReportPool(10, 100);
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            for (BlockingTask task : tasks) {
                task.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(10);
            assertThat(pool.getQueue()).isEmpty();
            assertThat(pool.getQueue().remainingCapacity()).isEqualTo(100);
            assertThat(pool.allowsCoreThreadTimeOut()).isTrue();
            assertThat(pool.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
        } finally {
            tasks.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(3)
    @DisplayName("Q13.08 · fix 2: core 1, max 50, queue 4: the burst fills the queue first, then grows to 6 threads")
    void q13_08_burstPoolGrowsOnceItsQueueIsFull() throws Exception {
        ThreadPoolExecutor pool = Q13_08.burstReportPool(1, 50, 4);
        List<BlockingTask> tasks = blockingTasks(pool, 10);
        try {
            List<BlockingTask> running = new ArrayList<>(tasks.subList(5, 10));
            running.addFirst(tasks.getFirst());
            for (BlockingTask task : running) {
                task.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(6);
            assertThat(pool.getQueue()).hasSize(4);
            assertThat(tasks.subList(1, 5)).noneMatch(BlockingTask::hasStarted); // queued earlier, still waiting
        } finally {
            tasks.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(10);
    }

    @Test
    @DisplayName("Q13.11 · a cached pool starts one thread per blocked call: 200 calls, 200 partner-calls threads")
    void q13_11_cachedPoolGrowsWithTheBlockedCalls() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Q13_11.partnerCallsBefore();
        List<BlockingTask> calls = blockingTasks(pool, 200);
        try {
            for (BlockingTask call : calls) {
                call.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(200);
            assertThat(pool.getLargestPoolSize()).isEqualTo(200);
            assertThat(pool.getQueue()).isEmpty();
            ThreadMXBean threads = ManagementFactory.getThreadMXBean();
            assertThat(threads.getThreadCount()).isGreaterThanOrEqualTo(200);
            Map<String, Long> groups = ThreadsByPool.group(threads.dumpAllThreads(false, false));
            assertThat(groups)
                    .containsEntry("partner-calls · TIMED_WAITING · java.util.concurrent.CountDownLatch.await", 200L);
        } finally {
            calls.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("Q13.11 · the bounded replacement: 20 threads, 50 queued, the other 130 calls shed and counted")
    void q13_11_boundedPoolHoldsItsSizeAndSheds() throws Exception {
        SheddingPolicy shed = new SheddingPolicy();
        ThreadPoolExecutor pool = Q13_11.partnerCallsAfter(20, 50, shed);
        List<BlockingTask> calls = blockingTasks(pool, 200);
        try {
            for (BlockingTask call : calls.subList(0, 20)) {
                call.awaitStarted();
            }

            assertThat(pool.getPoolSize()).isEqualTo(20);
            assertThat(pool.getLargestPoolSize()).isEqualTo(20);
            assertThat(pool.getQueue()).hasSize(50);
            assertThat(shed.shedCount()).isEqualTo(130);
        } finally {
            calls.getFirst().release();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(pool.getCompletedTaskCount()).isEqualTo(70);
    }

    @RepeatedTest(3)
    @DisplayName("Q13.20 · non-async stages run on the caller or the completing thread; async ones on their executor")
    void q13_20() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_20.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(6);
        assertThat(result.lines().subList(0, 4))
                .containsExactly(
                        "1 thenApply on a completed future: main",
                        "2 thenApply, then complete() from another thread: completer",
                        "3 thenApply on a running supplyAsync: pricing-1",
                        "4 thenApply on the same future after join(): main");
        assertThat(result.lines().get(4))
                .startsWith("5 thenApplyAsync without an executor: ForkJoinPool.commonPool-worker-");
        assertThat(result.lines().get(5)).isEqualTo("6 thenApplyAsync with the pricing executor: pricing-1");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.21 · a failure skips thenApply and reaches whenComplete, exceptionally, handle, join and get")
    void q13_21() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_21.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "recovered.join() = -1, thenApply ran 0 times",
                        "whenComplete saw value=null, failure=CompletionException caused by"
                                + " java.lang.IllegalStateException: pricing down; its own future failed: true",
                        "exceptionally saw CompletionException caused by java.lang.IllegalStateException: pricing down",
                        "handle saw value=null, failure=CompletionException caused by java.lang.IllegalStateException:"
                                + " pricing down",
                        "join() threw CompletionException caused by java.lang.IllegalStateException: pricing down",
                        "get() threw ExecutionException caused by java.lang.IllegalStateException: pricing down",
                        "exceptionNow() returned java.lang.IllegalStateException: pricing down",
                        "on the failed future itself, exceptionally saw java.lang.IllegalArgumentException: unknown sku",
                        "one stage later, exceptionally saw CompletionException caused by"
                                + " java.lang.IllegalArgumentException: unknown sku");
    }

    // Executes `count` tasks that share one release latch, so releasing any of them releases all.
    private static List<BlockingTask> blockingTasks(ThreadPoolExecutor pool, int count) {
        CountDownLatch release = new CountDownLatch(1);
        List<BlockingTask> tasks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            BlockingTask task = new BlockingTask(release);
            tasks.add(task);
            pool.execute(task);
        }
        return tasks;
    }
}
