package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FutureCancellationTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("cancel-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §2 · cancel on a task that has not started: it never runs")
    void cancelBeforeStart() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            BlockingTask blocker = new BlockingTask();
            pool.execute(blocker);
            blocker.awaitStarted();
            AtomicBoolean ran = new AtomicBoolean();
            Future<?> queued = pool.submit(() -> ran.set(true));

            assertThat(queued.cancel(false)).isTrue();
            blocker.release();
            Pools.shutdownAndAwait(pool); // the worker took the cancelled task off the queue and skipped it

            assertThat(ran).isFalse();
            assertThat(queued.isCancelled()).isTrue();
            assertThat(queued.isDone()).isTrue();
            assertThat(queued.state()).isEqualTo(Future.State.CANCELLED);
            assertThatThrownBy(queued::get).isInstanceOf(CancellationException.class);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M13 §2 · cancel(true) interrupts a running FutureTask and get throws CancellationException")
    void cancelTrueInterrupts() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            BlockingTask running = new BlockingTask();
            Future<String> future = pool.submit((java.util.concurrent.Callable<String>) running);
            running.awaitStarted();

            assertThat(future.cancel(true)).isTrue();

            running.awaitInterrupted();
            assertThat(future.isCancelled()).isTrue();
            assertThatThrownBy(future::get).isInstanceOf(CancellationException.class);
            // The pool clears the interrupt before the next task: the same worker runs it uninterrupted.
            assertThat(pool.submit(() -> Thread.currentThread().isInterrupted()).get(10, TimeUnit.SECONDS))
                    .isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §2 · cancel(false) on a running task lets it finish but its result is discarded")
    void cancelFalseLetsItRun() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            StubbornTask running = new StubbornTask();
            Future<String> future = pool.submit(running);
            running.awaitStarted();

            assertThat(future.cancel(false)).isTrue();
            assertThat(future.state()).isEqualTo(Future.State.CANCELLED);
            running.release();
            running.awaitFinished(); // the task ran to the end and returned its value

            assertThat(running.wasInterrupted()).isFalse(); // cancel(false) never interrupts
            assertThatThrownBy(future::get).isInstanceOf(CancellationException.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §2 · a task that ignores interruption keeps running after cancel(true) while the Future already reports cancelled")
    void cancelledIsNotStopped() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            StubbornTask stubborn = new StubbornTask();
            Future<String> future = pool.submit(stubborn);
            stubborn.awaitStarted();

            assertThat(future.cancel(true)).isTrue();
            stubborn.awaitInterrupted();

            assertThat(future.isCancelled()).isTrue();
            assertThat(future.isDone()).isTrue();
            assertThat(future.state()).isEqualTo(Future.State.CANCELLED);
            assertThat(stubborn.hasFinished()).isFalse(); // still running, and still holding the pool's only thread
            assertThatThrownBy(future::resultNow)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Task was cancelled");
            stubborn.release();
            stubborn.awaitFinished(); // it returned "finished anyway"; the Future discards it
            assertThatThrownBy(future::get).isInstanceOf(CancellationException.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §2 · cancel on a completed task returns false and changes nothing")
    void cancelAfterCompletion() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            Future<String> future = pool.submit(() -> "done");
            assertThat(future.get(10, TimeUnit.SECONDS)).isEqualTo("done");

            assertThat(future.cancel(true)).isFalse();
            assertThat(future.isCancelled()).isFalse();
            assertThat(future.resultNow()).isEqualTo("done");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
