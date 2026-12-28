package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShutdownTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("s02-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §2 · shutdown lets queued tasks finish and rejects new ones")
    void shutdownDrainsTheQueue() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            BlockingTask running = new BlockingTask();
            Future<?> first = pool.submit((Runnable) running);
            running.awaitStarted();
            Future<String> queued = pool.submit(() -> "queued ran");

            pool.shutdown();

            assertThat(pool.isShutdown()).isTrue();
            assertThat(pool.isTerminated()).isFalse(); // a task is still running and one is queued
            assertThatThrownBy(() -> pool.submit(() -> "too late"))
                    .isInstanceOf(RejectedExecutionException.class)
                    .hasMessageContaining("Shutting down");
            running.release();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
            assertThat(first.state()).isEqualTo(Future.State.SUCCESS);
            assertThat(queued.resultNow()).isEqualTo("queued ran"); // the queued task still ran after shutdown
            assertThat(running.wasInterrupted()).isFalse(); // shutdown interrupts only idle workers
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M13 §2 · shutdownNow interrupts the running task and returns the tasks never started")
    void shutdownNowInterruptsAndDrains() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        BlockingTask running = new BlockingTask();
        Future<?> first = pool.submit((Runnable) running);
        running.awaitStarted();
        Future<String> second = pool.submit(() -> "second");
        Future<String> third = pool.submit(() -> "third");

        List<Runnable> neverStarted = pool.shutdownNow();

        running.awaitInterrupted();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        // The list holds the FutureTasks that submit returned, in queue order: the very same objects.
        assertThat(neverStarted).hasSize(2);
        assertThat(neverStarted.get(0)).isSameAs(second);
        assertThat(neverStarted.get(1)).isSameAs(third);
        assertThat(first.isDone()).isTrue();
        // Nobody completes a drained task's Future: it stays "not completed", and get() waits until its timeout.
        assertThat(second.isDone()).isFalse();
        assertThat(second.state()).isEqualTo(Future.State.RUNNING);
        assertThatThrownBy(() -> second.get(100, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("M13 §2 · awaitTermination returns false while a task ignores the interrupt from shutdownNow")
    void stubbornTaskKeepsThePoolAlive() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(1, DAEMONS);
        StubbornTask stubborn = new StubbornTask();
        pool.submit(stubborn);
        stubborn.awaitStarted();

        pool.shutdownNow();
        stubborn.awaitInterrupted();

        assertThat(pool.awaitTermination(200, TimeUnit.MILLISECONDS)).isFalse(); // a bound, not a duration
        assertThat(pool.isTerminating()).isTrue();
        assertThat(pool.isTerminated()).isFalse();
        stubborn.release();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    @DisplayName("M13 §2 · the run state moves forward only: Running, Shutting down, Terminated in toString")
    void runStateInToString() throws Exception {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(1, DAEMONS);
        BlockingTask running = new BlockingTask();
        pool.execute(running);
        running.awaitStarted();
        assertThat(pool.toString()).contains("[Running, pool size = 1, active threads = 1");

        pool.shutdown();
        assertThat(pool.toString()).contains("[Shutting down, pool size = 1");

        running.release();
        Pools.shutdownAndAwait(pool);
        assertThat(pool.toString()).contains("[Terminated, pool size = 0");
        pool.shutdown(); // "Invocation has no additional effect if already shut down."
        assertThat(pool.isTerminated()).isTrue();
    }

    @Test
    @DisplayName("M13 §2 · the terminated() hook runs once, before awaitTermination returns")
    void terminatedHookRuns() throws Exception {
        List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(
                        1, 1, 0, TimeUnit.MILLISECONDS, new java.util.concurrent.LinkedBlockingQueue<>(), DAEMONS) {
                    @Override
                    protected void terminated() {
                        events.add("terminated() on " + Thread.currentThread().getName());
                    }
                };
        pool.execute(() -> events.add("task"));
        pool.shutdown();

        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(events).hasSize(2).startsWith("task");
        assertThat(events.get(1)).startsWith("terminated() on ");
    }
}
