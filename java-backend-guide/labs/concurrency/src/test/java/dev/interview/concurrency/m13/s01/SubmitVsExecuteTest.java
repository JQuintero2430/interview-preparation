package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.lang.Thread.UncaughtExceptionHandler;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubmitVsExecuteTest {

    private static final IllegalStateException BOOM = new IllegalStateException("boom");

    private static final Runnable FAILING = () -> {
        throw BOOM;
    };

    @Test
    @DisplayName(
            "M13 §1 · submit captures a task's exception in the Future and get throws ExecutionException with it as the cause")
    void submitCapturesTheException() throws Exception {
        List<Throwable> uncaught = new CopyOnWriteArrayList<>();
        ExecutorService pool =
                Executors.newFixedThreadPool(1, PoolThreads.named("orders", true, (t, e) -> uncaught.add(e)));
        try {
            Future<?> future = pool.submit(FAILING);

            assertThatThrownBy(() -> future.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isSameAs(BOOM);
            assertThat(future.state()).isEqualTo(Future.State.FAILED);
            // The worker survived: the exception never left the FutureTask, so the same thread runs the next task.
            assertThat(pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS))
                    .isEqualTo("orders-1");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
        assertThat(uncaught).isEmpty();
    }

    @Test
    @DisplayName("M13 §1 · execute lets a task's exception reach the worker's UncaughtExceptionHandler")
    void executeReachesTheHandler() throws Exception {
        CountDownLatch reported = new CountDownLatch(1);
        AtomicReference<String> reportingThread = new AtomicReference<>();
        AtomicReference<Throwable> reportedError = new AtomicReference<>();
        UncaughtExceptionHandler handler = (thread, error) -> {
            reportingThread.set(thread.getName());
            reportedError.set(error);
            reported.countDown();
        };
        ExecutorService pool = Executors.newFixedThreadPool(1, PoolThreads.named("orders", true, handler));
        try {
            pool.execute(FAILING);

            assertThat(reported.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(reportingThread.get()).isEqualTo("orders-1");
            assertThat(reportedError.get()).isSameAs(BOOM);
            // The exception ended orders-1; the pool created orders-2 to replace it (§3).
            assertThat(pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS))
                    .isEqualTo("orders-2");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §1 · with the default thread factory and no handler, the JVM prints the exception with pool-1-thread-1")
    void defaultHandlerPrintsTheWorkerName() throws IOException, InterruptedException {
        ChildJvm.Result result = ChildJvm.run(UnnamedPoolProbe.class, Map.of(), List.of());

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .contains("Exception in thread \"pool-1-thread-1\" java.lang.IllegalStateException: boom")
                .contains("next task ran on pool-1-thread-2");
    }
}
