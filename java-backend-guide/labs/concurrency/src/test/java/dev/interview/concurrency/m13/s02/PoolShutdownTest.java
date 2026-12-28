package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PoolShutdownTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("graceful-", 1).daemon().factory();
    private static final Duration LONG = Duration.ofSeconds(10);
    private static final Duration SHORT = Duration.ofMillis(200);

    @Test
    @DisplayName("M13 §2 · two-phase shutdown: tasks that finish within the grace period need no interrupt")
    void finishesWithinGrace() {
        ExecutorService pool = Executors.newFixedThreadPool(2, DAEMONS);
        Future<String> task = pool.submit(() -> "done");

        ShutdownReport report = PoolShutdown.shutdownGracefully(pool, LONG, LONG);

        assertThat(report).isEqualTo(new ShutdownReport(true, false, java.util.List.of()));
        assertThat(task.resultNow()).isEqualTo("done");
    }

    @Test
    @DisplayName(
            "M13 §2 · two-phase shutdown: after the grace period it interrupts, and cancels the tasks never started")
    void interruptsAfterGrace() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        BlockingTask running = new BlockingTask();
        pool.execute(running);
        running.awaitStarted();
        Future<String> queued = pool.submit(() -> "never");

        ShutdownReport report = PoolShutdown.shutdownGracefully(pool, SHORT, LONG);

        assertThat(report.terminated()).isTrue();
        assertThat(report.forced()).isTrue();
        assertThat(report.neverStarted()).singleElement().isSameAs(queued);
        assertThat(running.wasInterrupted()).isTrue();
        // Cancelled by PoolShutdown, so a thread waiting in get() gets an answer instead of waiting forever.
        assertThat(queued.isCancelled()).isTrue();
        assertThatThrownBy(queued::get).isInstanceOf(CancellationException.class);
    }

    @Test
    @DisplayName("M13 §2 · two-phase shutdown: a task that ignores interruption is reported as not terminated")
    void reportsAStubbornTask() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        StubbornTask stubborn = new StubbornTask();
        pool.submit(stubborn);
        stubborn.awaitStarted();
        try {
            ShutdownReport report = PoolShutdown.shutdownGracefully(pool, SHORT, SHORT);

            assertThat(report.terminated()).isFalse();
            assertThat(report.forced()).isTrue();
            assertThat(pool.isTerminated()).isFalse();
        } finally {
            stubborn.release();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("M13 §2 · two-phase shutdown: an interrupted caller stops the pool at once and keeps its interrupt")
    void interruptedCaller() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        BlockingTask running = new BlockingTask();
        pool.execute(running);
        running.awaitStarted();
        AtomicReference<ShutdownReport> report = new AtomicReference<>();
        AtomicBoolean callerInterrupted = new AtomicBoolean();
        CountDownLatch returned = new CountDownLatch(1);
        Thread caller = Threads.startDaemon("stopper", () -> {
            report.set(PoolShutdown.shutdownGracefully(pool, LONG, LONG));
            callerInterrupted.set(Thread.currentThread().isInterrupted());
            returned.countDown();
        });
        ThreadStates.awaitWaiting(caller);

        caller.interrupt();

        assertThat(returned.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(callerInterrupted).isTrue();
        assertThat(report.get().forced()).isTrue();
        running.awaitInterrupted();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
}
