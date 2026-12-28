package dev.interview.concurrency.m13.s02;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FutureStatesTest {

    private static final ThreadFactory DAEMONS =
            Thread.ofPlatform().name("states-", 1).daemon().factory();

    @Test
    @DisplayName("M13 §2 · Future.state reports RUNNING, SUCCESS, FAILED and CANCELLED")
    void theFourStates() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            BlockingTask blocker = new BlockingTask();
            Future<?> running = pool.submit((Runnable) blocker);
            blocker.awaitStarted();
            Future<String> queued = pool.submit(() -> "never started yet");

            // RUNNING means "not completed": the task that runs and the one still in the queue both report it.
            assertThat(running.state()).isEqualTo(Future.State.RUNNING);
            assertThat(queued.state()).isEqualTo(Future.State.RUNNING);
            assertThatThrownBy(queued::resultNow)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Task has not completed");
            blocker.release();

            Future<String> succeeded = pool.submit(() -> "ok");
            Future<String> failed = pool.submit(() -> {
                throw new IllegalStateException("boom");
            });
            succeeded.get(10, TimeUnit.SECONDS);
            Pools.shutdownAndAwait(pool);

            assertThat(succeeded.state()).isEqualTo(Future.State.SUCCESS);
            assertThat(succeeded.resultNow()).isEqualTo("ok");
            assertThatThrownBy(succeeded::exceptionNow)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Task completed with a result");
            assertThat(failed.state()).isEqualTo(Future.State.FAILED);
            assertThat(failed.exceptionNow())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("boom");
            assertThatThrownBy(failed::resultNow)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Task completed with exception");
            assertThat(queued.resultNow()).isEqualTo("never started yet");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("M13 §2 · isDone is true after success, failure and cancellation alike")
    void isDoneIsNotSuccess() throws Exception {
        FutureTask<String> ok = new FutureTask<>(() -> "ok");
        FutureTask<String> failing = new FutureTask<>(() -> {
            throw new IllegalStateException("boom");
        });
        FutureTask<String> cancelled = new FutureTask<>(() -> "never");
        ok.run();
        failing.run();
        cancelled.cancel(false);

        assertThat(ok.isDone()).isTrue();
        assertThat(failing.isDone()).isTrue();
        assertThat(cancelled.isDone()).isTrue();
        assertThat(ok.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(failing.state()).isEqualTo(Future.State.FAILED);
        assertThat(cancelled.state()).isEqualTo(Future.State.CANCELLED);
        assertThat(cancelled.isCancelled()).isTrue();
        assertThatThrownBy(cancelled::exceptionNow)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Task was cancelled");
    }

    @Test
    @DisplayName("M13 §2 · submit wraps the task in a FutureTask, which runs its callable at most once")
    void futureTaskIsTheAdapter() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1, DAEMONS);
        try {
            Future<String> submitted = pool.submit(() -> "x");
            assertThat(submitted).isInstanceOf(FutureTask.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
        AtomicInteger calls = new AtomicInteger();
        FutureTask<Integer> task = new FutureTask<>(calls::incrementAndGet);

        task.run();
        task.run(); // a completed FutureTask ignores run()

        assertThat(calls).hasValue(1);
        assertThat(task.get()).isEqualTo(1);
    }
}
