package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WorkerReplacementTest {

    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final Callable<String> THREAD_NAME =
            () -> Thread.currentThread().getName();

    @Test
    @DisplayName("M13 §3 · a task that throws from execute ends its worker and the pool starts a replacement")
    void executeFailureReplacesTheWorker() throws Exception {
        RecordingThreadFactory threads = new RecordingThreadFactory("replaced");
        ThreadPoolExecutor pool = singleThreadPool(threads);
        try {
            pool.execute(() -> {
                throw new IllegalStateException("boom");
            });
            Awaitility.await().atMost(BOUND).until(() -> threads.uncaught().size() == 1);
            Awaitility.await()
                    .atMost(BOUND)
                    .until(() -> !threads.created().getFirst().isAlive());

            String next = pool.submit(THREAD_NAME).get(BOUND.toMillis(), TimeUnit.MILLISECONDS);

            assertThat(threads.uncaught().getFirst()).hasMessage("boom"); // it reached the thread's handler
            assertThat(next).isEqualTo("replaced-2"); // the first worker died; its replacement runs the next task
            assertThat(threads.created()).hasSize(2);
            assertThat(pool.getPoolSize()).isEqualTo(1); // back to core
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · a task that throws from submit leaves its worker alive")
    void submitFailureKeepsTheWorker() throws Exception {
        RecordingThreadFactory threads = new RecordingThreadFactory("kept");
        ThreadPoolExecutor pool = singleThreadPool(threads);
        try {
            Future<String> failed = pool.submit(() -> {
                throw new IllegalStateException("boom");
            });
            ExecutionException thrown = catchExecution(failed);

            String next = pool.submit(THREAD_NAME).get(BOUND.toMillis(), TimeUnit.MILLISECONDS);

            assertThat(thrown).hasCauseInstanceOf(IllegalStateException.class); // kept inside the FutureTask
            assertThat(next).isEqualTo("kept-1"); // the same worker runs the next task
            assertThat(threads.created()).hasSize(1);
            assertThat(threads.uncaught()).isEmpty();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static ThreadPoolExecutor singleThreadPool(RecordingThreadFactory threads) {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), threads);
    }

    private static ExecutionException catchExecution(Future<?> future) throws Exception {
        try {
            future.get(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            return e;
        }
        throw new AssertionError("the task did not fail");
    }
}
