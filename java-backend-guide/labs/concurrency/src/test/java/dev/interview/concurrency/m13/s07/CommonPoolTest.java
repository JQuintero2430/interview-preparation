package dev.interview.concurrency.m13.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommonPoolTest {

    private static final long BOUND_SECONDS = Pools.DEFAULT_BOUND.toSeconds();

    @Test
    @DisplayName("M13 §7 · the common pool ignores shutdown, shutdownNow and close, and keeps running tasks")
    void commonPoolIgnoresShutdown() throws Exception {
        ForkJoinPool common = ForkJoinPool.commonPool();

        common.shutdown();
        assertThat(common.shutdownNow()).isEmpty();
        common.close(); // returns at once: nothing to wait for

        assertThat(common.isShutdown()).isFalse();
        assertThat(common.isTerminated()).isFalse();
        assertThat(common.submit(() -> "still running").get(BOUND_SECONDS, TimeUnit.SECONDS))
                .isEqualTo("still running");
    }

    @Test
    @DisplayName("M13 §7 · common-pool threads are daemons named ForkJoinPool.commonPool-worker-N")
    void commonPoolWorkers() throws Exception {
        Callable<Thread> currentThread = Thread::currentThread;
        Thread worker = ForkJoinPool.commonPool().submit(currentThread).get(BOUND_SECONDS, TimeUnit.SECONDS);

        assertThat(worker.isDaemon()).isTrue();
        assertThat(worker.getName()).matches("ForkJoinPool\\.commonPool-worker-\\d+");
    }

    @Test
    @DisplayName("M13 §7 · a ForkJoinTask forked outside any pool runs in the common pool")
    void forkOutsideAPoolUsesTheCommonPool() throws InterruptedException {
        AtomicReference<Thread> ranOn = new AtomicReference<>();
        CountDownLatch ran = new CountDownLatch(1);
        RecursiveAction step = new RecursiveAction() {
            @Override
            protected void compute() {
                ranOn.set(Thread.currentThread());
                ran.countDown();
            }
        };

        assertThat(ForkJoinTask.inForkJoinPool()).isFalse();
        step.fork(); // not joined: the test thread only waits on the latch, so it cannot run the task itself

        assertThat(ran.await(BOUND_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(ranOn.get()).isInstanceOf(ForkJoinWorkerThread.class);
        assertThat(((ForkJoinWorkerThread) ranOn.get()).getPool()).isSameAs(ForkJoinPool.commonPool());
    }
}
