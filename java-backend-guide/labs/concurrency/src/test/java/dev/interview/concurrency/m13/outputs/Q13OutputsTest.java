package dev.interview.concurrency.m13.outputs;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.testsupport.ChildJvm;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Claims of the M13 question bank (Q13.01 to Q13.28). Output questions run their Q13_mm main in a child JVM, so the
// output is that of a real program, with standard error merged into it: a stack trace printed by the JVM's default
// handling would appear among the lines and fail the exact assertion.
class Q13OutputsTest {

    @Test
    @DisplayName(
            "Q13.02 · submit keeps the exception in the Future; execute sends it to the handler and replaces the worker")
    void q13_02() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_02.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "submit: get() threw ExecutionException, cause java.lang.IllegalStateException: from submit",
                        "submit: state FAILED, next task on orders-1",
                        "handler on orders-1: java.lang.IllegalStateException: from execute",
                        "execute: next task on orders-2");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.05 · cancel(true) on a task that ignores interruption: cancelled at once, the task runs on")
    void q13_05() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_05.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "cancel(true) returned true",
                        "isCancelled=true isDone=true state=CANCELLED",
                        "task still running: true, interrupts seen: 1",
                        "get() threw java.util.concurrent.CancellationException",
                        "cancel(true) again returned false",
                        "after the task returned: state=CANCELLED",
                        "next task on worker-1, interrupted=false");
    }

    @RepeatedTest(3)
    @DisplayName("Q13.07 · core 2, max 4, queue 2: threads, then queue, then threads to max, then the 7th is rejected")
    void q13_07() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q13_07.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "task 1: threads=1 queued=0",
                        "task 2: threads=2 queued=0",
                        "task 3: threads=2 queued=1",
                        "task 4: threads=2 queued=2",
                        "task 5: threads=3 queued=2",
                        "task 6: threads=4 queued=2",
                        "task 7: rejected [Running, pool size = 4, active threads = 4, queued tasks = 2, completed"
                                + " tasks = 0]",
                        "running: task 1 on bounded-1, task 2 on bounded-2, task 5 on bounded-3, task 6 on bounded-4",
                        "after shutdown: completed=6 largest=4");
    }

    @Test
    @DisplayName("Q13.03 · unconfigurableExecutorService and newSingleThreadScheduledExecutor hide the pool class")
    void q13_03_wrappersHideThePool() throws Exception {
        ThreadPoolExecutor inner = (ThreadPoolExecutor) Executors.newFixedThreadPool(2);
        ExecutorService wrapped = Executors.unconfigurableExecutorService(inner);
        ScheduledExecutorService single = Executors.newSingleThreadScheduledExecutor();
        ScheduledExecutorService scheduled = Executors.newScheduledThreadPool(1);
        try {
            assertThat(wrapped).isNotInstanceOf(ThreadPoolExecutor.class);
            assertThat(single).isNotInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(scheduled).isInstanceOf(ScheduledThreadPoolExecutor.class);
            assertThat(wrapped.submit(() -> "ran").get(10, TimeUnit.SECONDS)).isEqualTo("ran");
            wrapped.shutdown(); // the wrapper forwards the lifecycle to the pool it hides
            assertThat(inner.isShutdown()).isTrue();
        } finally {
            Pools.shutdownAndAwait(inner);
            Pools.shutdownAndAwait(single);
            Pools.shutdownAndAwait(scheduled);
        }
    }

    @Test
    @DisplayName("Q13.04 · awaitTermination without a prior shutdown waits out its timeout and returns false")
    void q13_04_awaitTerminationWithoutShutdown() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        try {
            pool.submit(() -> "done").get(10, TimeUnit.SECONDS);

            assertThat(pool.awaitTermination(100, TimeUnit.MILLISECONDS)).isFalse();
            assertThat(pool.isShutdown()).isFalse();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @RepeatedTest(20)
    @DisplayName("Q13.06 · below core, execute starts a new thread even though an existing worker is idle")
    void q13_06_belowCoreStartsAThreadEvenWhenOneIsIdle() throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        try {
            pool.submit(() -> "first").get(10, TimeUnit.SECONDS); // the only worker is now idle (or about to be)
            assertThat(pool.getPoolSize()).isEqualTo(1);

            pool.submit(() -> "second").get(10, TimeUnit.SECONDS);

            assertThat(pool.getPoolSize()).isEqualTo(2);
            assertThat(pool.getLargestPoolSize()).isEqualTo(2);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
