package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import dev.interview.concurrency.m13.support.Pools;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExecutorsFactoriesTest {

    @Test
    @DisplayName("M13 §1 · each Executors factory builds the pool its Javadoc names: fixed")
    void fixedThreadPool() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            ThreadPoolExecutor executor = (ThreadPoolExecutor) pool;
            assertThat(executor.getCorePoolSize()).isEqualTo(4);
            assertThat(executor.getMaximumPoolSize()).isEqualTo(4);
            assertThat(executor.getKeepAliveTime(TimeUnit.MILLISECONDS)).isZero();
            assertThat(executor.getQueue()).isInstanceOf(LinkedBlockingQueue.class);
            assertThat(executor.getQueue().remainingCapacity()).isEqualTo(Integer.MAX_VALUE);
            assertThat(executor.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §1 · each Executors factory builds the pool its Javadoc names: cached")
    void cachedThreadPool() throws InterruptedException {
        ExecutorService pool = Executors.newCachedThreadPool();
        try {
            ThreadPoolExecutor executor = (ThreadPoolExecutor) pool;
            assertThat(executor.getCorePoolSize()).isZero();
            assertThat(executor.getMaximumPoolSize()).isEqualTo(Integer.MAX_VALUE);
            assertThat(executor.getKeepAliveTime(TimeUnit.SECONDS)).isEqualTo(60);
            assertThat(executor.getQueue()).isInstanceOf(SynchronousQueue.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §1 · each Executors factory builds the pool its Javadoc names: single is wrapped, fixed(1) is not")
    void singleThreadExecutorIsWrapped() throws InterruptedException {
        ExecutorService single = Executors.newSingleThreadExecutor();
        ExecutorService fixedOne = Executors.newFixedThreadPool(1);
        try {
            assertThat(single).isNotInstanceOf(ThreadPoolExecutor.class);
            assertThat(single.getClass().getName())
                    .isEqualTo("java.util.concurrent.Executors$AutoShutdownDelegatedExecutorService");
            // newFixedThreadPool(1) is a plain ThreadPoolExecutor: any code holding it can add threads.
            ThreadPoolExecutor reconfigurable = (ThreadPoolExecutor) fixedOne;
            reconfigurable.setMaximumPoolSize(8);
            reconfigurable.setCorePoolSize(8);
            assertThat(reconfigurable.getCorePoolSize()).isEqualTo(8);
        } finally {
            Pools.shutdownAndAwait(single);
            Pools.shutdownAndAwait(fixedOne);
        }
    }

    @Test
    @DisplayName("M13 §1 · each Executors factory builds the pool its Javadoc names: scheduled and work-stealing")
    void scheduledAndWorkStealing() throws InterruptedException {
        ExecutorService scheduled = Executors.newScheduledThreadPool(2);
        ExecutorService stealing = Executors.newWorkStealingPool(3);
        try {
            assertThat(scheduled).isInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(((ScheduledThreadPoolExecutor) scheduled).getCorePoolSize())
                    .isEqualTo(2);
            assertThat(stealing).isInstanceOf(ForkJoinPool.class);
            assertThat(((ForkJoinPool) stealing).getParallelism()).isEqualTo(3);
            assertThat(((ForkJoinPool) stealing).getAsyncMode()).isTrue();
        } finally {
            Pools.shutdownAndAwait(scheduled);
            Pools.shutdownAndAwait(stealing);
        }
    }

    @Test
    @DisplayName("M13 §1 · each Executors factory builds the pool its Javadoc names: a new thread per task")
    void threadPerTask() throws Exception {
        ExecutorService platform =
                Executors.newThreadPerTaskExecutor(PoolThreads.named("per-task", true, (t, e) -> {}));
        ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor();
        try {
            assertThat(Pools.threadNames(platform, 3)).containsExactly("per-task-1", "per-task-2", "per-task-3");
            assertThat(virtual.submit(() -> Thread.currentThread().isVirtual()).get(10, TimeUnit.SECONDS))
                    .isTrue();
        } finally {
            Pools.shutdownAndAwait(platform);
            Pools.shutdownAndAwait(virtual);
        }
    }

    @Test
    @DisplayName(
            "M13 §1 · the default thread factory names workers pool-N-thread-M and makes them non-daemon, even when a daemon thread creates them")
    void defaultThreadFactory() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicReference<List<String>> names = new AtomicReference<>();
        try {
            // The first submissions create the workers, on the submitting thread: here a daemon thread.
            Thread submitter = Threads.startDaemon("daemon-submitter", () -> names.set(namesOf(pool)));
            Threads.joinAll(Threads.DEFAULT_BOUND, submitter);

            assertThat(names.get()).hasSize(2).allMatch(name -> name.matches("pool-\\d+-thread-[12]"));
            assertThat(pool.submit(() -> Thread.currentThread().isDaemon()).get(10, TimeUnit.SECONDS))
                    .isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static List<String> namesOf(ExecutorService pool) {
        try {
            return Pools.threadNames(pool, 2);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
