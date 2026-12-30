package dev.interview.concurrency.m13.s07;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.ForkJoinWorkerThread;
import java.util.concurrent.Future;
import java.util.concurrent.RecursiveAction;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ForkJoinPoolBasicsTest {

    private static final Duration BOUND = Pools.DEFAULT_BOUND;

    @Test
    @DisplayName("M13 §7 · ForkJoinPool is an ExecutorService and accepts plain Callables")
    void isAnExecutorService() throws Exception {
        ExecutorService pool = new ForkJoinPool(2);
        try {
            Future<Integer> answer = pool.submit(() -> 42);

            assertThat((Object) answer).isInstanceOf(ForkJoinTask.class);
            assertThat(answer.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo(42);
            List<Callable<String>> calls = List.of(() -> "a", () -> "b", () -> "c");
            assertThat(pool.invokeAll(calls)).extracting(Future::resultNow).containsExactly("a", "b", "c");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §7 · a ForkJoinPool's workers are daemon ForkJoinWorkerThreads named ForkJoinPool-N-worker-M")
    void workerThreads() throws Exception {
        ForkJoinPool pool = new ForkJoinPool(2);
        try {
            Callable<Thread> currentThread = Thread::currentThread;
            Thread worker = pool.submit(currentThread).get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(worker).isInstanceOf(ForkJoinWorkerThread.class);
            assertThat(((ForkJoinWorkerThread) worker).getPool()).isSameAs(pool);
            assertThat(worker.isDaemon()).isTrue();
            assertThat(worker.getName()).matches("ForkJoinPool-\\d+-worker-\\d+");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName(
            "M13 §7 · newWorkStealingPool is a ForkJoinPool in asyncMode; the ForkJoinPool constructors default to LIFO")
    void workStealingPoolIsAsync() throws InterruptedException {
        ExecutorService stealing = Executors.newWorkStealingPool(2);
        ForkJoinPool plain = new ForkJoinPool(2);
        try {
            assertThat(stealing).isInstanceOf(ForkJoinPool.class);
            assertThat(((ForkJoinPool) stealing).getAsyncMode()).isTrue();
            assertThat(plain.getAsyncMode()).isFalse();
        } finally {
            Pools.shutdownAndAwait(stealing);
            Pools.shutdownAndAwait(plain);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · one worker runs the tasks it forked and never joined newest-first by default")
    void localQueueIsLifoByDefault() throws InterruptedException {
        assertThat(orderOfForkedTasks(false)).containsExactly("C", "B", "A");
    }

    @RepeatedTest(20)
    @DisplayName("M13 §7 · in asyncMode one worker runs the tasks it forked oldest-first")
    void localQueueIsFifoInAsyncMode() throws InterruptedException {
        assertThat(orderOfForkedTasks(true)).containsExactly("A", "B", "C");
    }

    // A pool of one worker, so nobody can steal: the parent forks A, B, C onto the worker's own deque and returns, and
    // the worker then takes them from its deque in the order its mode dictates.
    private static List<String> orderOfForkedTasks(boolean asyncMode) throws InterruptedException {
        ForkJoinPool pool = new ForkJoinPool(1, ForkJoinPool.defaultForkJoinWorkerThreadFactory, null, asyncMode);
        List<String> ran = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(3);
        try {
            pool.execute(new Parent(ran, done));
            assertThat(done.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isTrue();
            return List.copyOf(ran);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static final class Parent extends RecursiveAction {

        private final transient List<String> ran;
        private final transient CountDownLatch done;

        Parent(List<String> ran, CountDownLatch done) {
            this.ran = ran;
            this.done = done;
        }

        @Override
        protected void compute() {
            for (String name : List.of("A", "B", "C")) {
                new Step(name, ran, done).fork();
            }
        }
    }

    private static final class Step extends RecursiveAction {

        private final String name;
        private final transient List<String> ran;
        private final transient CountDownLatch done;

        Step(String name, List<String> ran, CountDownLatch done) {
            this.name = name;
            this.ran = ran;
            this.done = done;
        }

        @Override
        protected void compute() {
            ran.add(name);
            done.countDown();
        }
    }
}
