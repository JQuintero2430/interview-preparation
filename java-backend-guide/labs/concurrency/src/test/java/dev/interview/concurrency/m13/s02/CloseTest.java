package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import dev.interview.testsupport.ChildJvm;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CloseTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("close-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §2 · close waits for running and queued tasks and leaves the pool terminated")
    void closeWaitsForEverything() throws Exception {
        BlockingTask running = new BlockingTask();
        Future<?> first;
        Future<String> queued;
        ExecutorService observed;
        try (ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS)) {
            observed = pool;
            first = pool.submit((Runnable) running);
            queued = pool.submit(() -> "queued ran");
            // Released from another thread; whenever that happens, close() returns only after both tasks have ended.
            Threads.startDaemon("releaser", () -> {
                try {
                    running.awaitStarted();
                    running.release();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        } // close(): shutdown, then wait until terminated

        assertThat(observed.isTerminated()).isTrue();
        assertThat(first.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(queued.resultNow()).isEqualTo("queued ran");
        assertThat(running.wasInterrupted()).isFalse();
    }

    @Test
    @DisplayName("M13 §2 · close interrupted while waiting calls shutdownNow, waits again and re-asserts the interrupt")
    void interruptedClose() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        BlockingTask running = new BlockingTask();
        pool.execute(running);
        running.awaitStarted();
        AtomicBoolean queuedRan = new AtomicBoolean();
        pool.execute(() -> queuedRan.set(true));
        AtomicBoolean interruptedAfterClose = new AtomicBoolean();
        CountDownLatch closed = new CountDownLatch(1);
        Thread closer = Threads.startDaemon("closer", () -> {
            pool.close();
            interruptedAfterClose.set(Thread.currentThread().isInterrupted());
            closed.countDown();
        });
        ThreadStates.awaitWaiting(closer); // inside awaitTermination

        closer.interrupt();

        running.awaitInterrupted(); // close() reacted with shutdownNow, which interrupted the running task
        assertThat(closed.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(interruptedAfterClose).isTrue();
        assertThat(pool.isTerminated()).isTrue();
        assertThat(queuedRan).isFalse(); // the queued task was drained, never run
    }

    @Test
    @DisplayName("M13 §2 · close on an already terminated pool returns at once")
    void closeAfterTermination() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        pool.close(); // "If already terminated, invoking this method has no effect."

        assertThat(pool.isTerminated()).isTrue();
    }

    @Test
    @DisplayName("M13 §2 · close called by a task of the same pool waits for itself and never returns")
    void selfCloseNeverReturns() throws Exception {
        ChildJvm.Result result = ChildJvm.run(SelfClosingPoolProbe.class, Map.of(), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains("close returned within the bound: false")
                .contains("pool shut down: true, terminated: false")
                .contains("after shutdownNow, close returned within the bound: false");
    }
}
