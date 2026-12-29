package dev.interview.concurrency.m13.s04;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// The four JDK rejection policies (M13 §4, R1). Each test saturates a one-thread pool with tasks blocked on a latch,
// so the next execute() is rejected for certain and nothing moves while the test reads the pool.
class RejectionPoliciesTest {

    @Test
    @DisplayName("M13 §4 · a ThreadPoolExecutor built without a handler uses AbortPolicy")
    void defaultHandlerIsAbort() throws InterruptedException {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1));
        try {
            assertThat(pool.getRejectedExecutionHandler()).isInstanceOf(ThreadPoolExecutor.AbortPolicy.class);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §4 · AbortPolicy throws RejectedExecutionException when queue and pool are full")
    void abortThrows() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(2, new ThreadPoolExecutor.AbortPolicy());
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            SmallPools.saturate(pool, release);
            assertThatThrownBy(() -> pool.execute(ran::incrementAndGet))
                    .isInstanceOf(RejectedExecutionException.class)
                    .hasMessageContaining("rejected from");
            assertThat(pool.getQueue()).hasSize(2); // the queued tasks are untouched
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ran).hasValue(0);
        assertThat(pool.getCompletedTaskCount()).isEqualTo(3); // the running task and the two queued ones
    }

    @Test
    @DisplayName("M13 §4 · CallerRunsPolicy runs the task on the submitting thread")
    void callerRunsOnSubmitter() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, new ThreadPoolExecutor.CallerRunsPolicy());
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> ranOn = new AtomicReference<>();
        try {
            SmallPools.saturate(pool, release);
            pool.execute(() -> ranOn.set(Thread.currentThread().getName()));
            // execute() returned only after the task had run, on this thread: the producer did the work itself and
            // could not submit anything else meanwhile. The pool's worker and queue are still exactly as before.
            assertThat(ranOn.get()).isEqualTo(Thread.currentThread().getName());
            assertThat(pool.getQueue()).hasSize(1);
            assertThat(pool.getActiveCount()).isEqualTo(1);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §4 · CallerRunsPolicy with submit runs the FutureTask on the caller and keeps its exception")
    void callerRunsSubmittedTaskKeepsException() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, new ThreadPoolExecutor.CallerRunsPolicy());
        CountDownLatch release = new CountDownLatch(1);
        Runnable failing = () -> {
            throw new IllegalStateException("audit store down");
        };
        try {
            SmallPools.saturate(pool, release);
            Future<?> future = pool.submit(failing); // no exception here: the FutureTask caught it on this thread
            assertThat(future.state()).isEqualTo(Future.State.FAILED);
            assertThatThrownBy(future::get)
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §4 · DiscardPolicy drops the task without a trace")
    void discardDropsSilently() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(2, new ThreadPoolExecutor.DiscardPolicy());
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            SmallPools.saturate(pool, release);
            assertThatCode(() -> pool.execute(ran::incrementAndGet)).doesNotThrowAnyException();
            assertThat(pool.getQueue()).hasSize(2);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ran).hasValue(0);
        assertThat(pool.getCompletedTaskCount()).isEqualTo(3); // nothing counts the dropped task
    }

    @Test
    @DisplayName("M13 §4 · a submitted task that DiscardPolicy drops leaves a Future that never completes")
    void discardedSubmitNeverCompletes() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, new ThreadPoolExecutor.DiscardPolicy());
        CountDownLatch release = new CountDownLatch(1);
        Future<?> dropped;
        try {
            SmallPools.saturate(pool, release);
            dropped = pool.submit(() -> {});
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        // The pool has terminated, so nothing can ever run the FutureTask: it reports RUNNING ("has not completed")
        // for good, and a caller without a timeout would wait forever.
        assertThat(pool.isTerminated()).isTrue();
        assertThat(dropped.isDone()).isFalse();
        assertThat(dropped.state()).isEqualTo(Future.State.RUNNING);
        assertThatThrownBy(() -> dropped.get(50, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("M13 §4 · DiscardOldestPolicy evicts the oldest queued task")
    void discardOldestEvictsHead() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(2, new ThreadPoolExecutor.DiscardOldestPolicy());
        CountDownLatch release = new CountDownLatch(1);
        List<String> ranInOrder = new CopyOnWriteArrayList<>();
        Runnable a = () -> ranInOrder.add("A");
        Runnable b = () -> ranInOrder.add("B");
        Runnable c = () -> ranInOrder.add("C");
        try {
            pool.execute(new BlockingTask(release));
            pool.execute(a);
            pool.execute(b); // the queue (capacity 2) now holds A, B and the only worker is blocked
            pool.execute(c); // full: the policy polls the head (A), then retries execute(C), which queues it
            assertThat(pool.getQueue()).containsExactly(b, c);
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(ranInOrder).containsExactly("B", "C");
    }

    @Test
    @DisplayName("M13 §4 · a submitted task that DiscardOldestPolicy evicts leaves a Future that never completes")
    void evictedSubmitNeverCompletes() throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, new ThreadPoolExecutor.DiscardOldestPolicy());
        CountDownLatch release = new CountDownLatch(1);
        Future<?> evicted;
        Future<?> newest;
        try {
            pool.execute(new BlockingTask(release));
            evicted = pool.submit(() -> {}); // queued
            newest = pool.submit(() -> {}); // queue full: the policy evicts the first FutureTask, not cancelling it
        } finally {
            release.countDown();
            Pools.shutdownAndAwait(pool);
        }
        assertThat(newest.state()).isEqualTo(Future.State.SUCCESS);
        assertThat(evicted.isDone()).isFalse();
        assertThat(evicted.isCancelled()).isFalse();
    }

    static Stream<Arguments> policies() {
        return Stream.of(
                Arguments.of("AbortPolicy", new ThreadPoolExecutor.AbortPolicy(), true),
                Arguments.of("CallerRunsPolicy", new ThreadPoolExecutor.CallerRunsPolicy(), false),
                Arguments.of("DiscardPolicy", new ThreadPoolExecutor.DiscardPolicy(), false),
                Arguments.of("DiscardOldestPolicy", new ThreadPoolExecutor.DiscardOldestPolicy(), false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("policies")
    @DisplayName("M13 §4 · after shutdown AbortPolicy throws and the other three policies drop the task silently")
    void afterShutdown(String name, RejectedExecutionHandler handler, boolean throwsException)
            throws InterruptedException {
        ThreadPoolExecutor pool = SmallPools.oneThread(1, handler);
        Pools.shutdownAndAwait(pool);
        AtomicInteger ran = new AtomicInteger();
        if (throwsException) {
            assertThatThrownBy(() -> pool.execute(ran::incrementAndGet)).isInstanceOf(RejectedExecutionException.class);
        } else {
            assertThatCode(() -> pool.execute(ran::incrementAndGet)).doesNotThrowAnyException();
        }
        assertThat(ran).hasValue(0); // CallerRunsPolicy included: after shutdown it discards instead of running
        assertThat(pool.getQueue()).isEmpty();
    }
}
