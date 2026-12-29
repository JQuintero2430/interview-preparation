package dev.interview.concurrency.m13.s03;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HooksTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    record Report(Runnable task, Throwable failure, String thread) {}

    @Test
    @DisplayName(
            "M13 §3 · afterExecute sees the exception of an executed task and can read a submitted task's failure from its Future")
    void afterExecuteSeesBothKindsOfFailure() throws Exception {
        List<Report> reports = new CopyOnWriteArrayList<>();
        RecordingThreadFactory threads = new RecordingThreadFactory("hooked");
        ThreadPoolExecutor pool = new FailureReportingExecutor(
                1,
                1,
                Duration.ZERO,
                new LinkedBlockingQueue<>(),
                threads,
                (task, failure) -> reports.add(
                        new Report(task, failure, Thread.currentThread().getName())));
        try {
            Runnable executed = () -> {
                throw new IllegalStateException("from execute");
            };
            pool.execute(executed);
            Future<String> submitted = pool.submit(() -> {
                throw new IllegalArgumentException("from submit");
            });
            Awaitility.await().atMost(BOUND).until(() -> reports.size() == 2);
            Awaitility.await().atMost(BOUND).until(() -> threads.uncaught().size() == 1);

            Report first = reports.get(0);
            assertThat(first.task()).isSameAs(executed); // execute hands the pool the Runnable itself
            assertThat(first.failure())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("from execute");
            Report second = reports.get(1);
            assertThat(second.task()).isSameAs(submitted); // submit hands it the FutureTask it returned
            assertThat(second.failure())
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("from submit");
            assertThat(first.thread()).isEqualTo("hooked-1"); // the hook runs on the worker that ran the task
            assertThat(second.thread()).isEqualTo("hooked-2"); // the execute failure replaced the first worker
            assertThat(threads.uncaught()).singleElement().isSameAs(first.failure()); // still reaches the handler
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §3 · afterExecute reports nothing for a successful or a cancelled task")
    void successAndCancellationAreNotFailures() throws Exception {
        List<Report> reports = new CopyOnWriteArrayList<>();
        ThreadPoolExecutor pool = new FailureReportingExecutor(
                1,
                1,
                Duration.ZERO,
                new LinkedBlockingQueue<>(),
                new RecordingThreadFactory("quiet"),
                (task, failure) -> reports.add(
                        new Report(task, failure, Thread.currentThread().getName())));
        try {
            BlockingTask blocker = new BlockingTask();
            pool.execute(blocker);
            blocker.awaitStarted();
            Future<String> succeeded = pool.submit(() -> "fine");
            Future<String> cancelled = pool.submit(() -> "never");
            cancelled.cancel(false); // still queued: it will be skipped when a worker reaches it
            Runnable marker = () -> {
                throw new IllegalStateException("marker");
            };
            pool.execute(marker);
            blocker.release();

            // One thread runs the four tasks in order, so once the marker is reported, the hook has already run for
            // the successful and the cancelled task.
            Awaitility.await().atMost(BOUND).until(() -> !reports.isEmpty());
            assertThat(succeeded.resultNow()).isEqualTo("fine");
            assertThat(cancelled.state()).isEqualTo(Future.State.CANCELLED);
            assertThat(reports).singleElement().extracting(Report::task).isSameAs(marker);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
