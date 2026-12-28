package dev.interview.concurrency.m13.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// Shared by module 13's tests (M13 plan §1). Created by SEC-M13-01, read-only afterwards. Every wait has a bound, so a
// stuck pool fails the test instead of hanging the build, and nothing here sleeps.
public final class Pools {

    public static final Duration DEFAULT_BOUND = Duration.ofSeconds(10);

    private Pools() {}

    // shutdown(), then fails the test if the pool has not terminated within the bound. A pool that does not terminate
    // is stopped with shutdownNow() first, so its threads do not outlive the test.
    public static void shutdownAndAwait(ExecutorService pool, Duration bound) throws InterruptedException {
        pool.shutdown();
        if (!pool.awaitTermination(bound.toNanos(), TimeUnit.NANOSECONDS)) {
            pool.shutdownNow();
            throw new AssertionError("pool did not terminate within " + bound + ": " + pool);
        }
    }

    public static void shutdownAndAwait(ExecutorService pool) throws InterruptedException {
        shutdownAndAwait(pool, DEFAULT_BOUND);
    }

    // Submits `tasks` tasks that each return the name of the thread running them, and returns the names in task
    // order. A fresh pool that starts a thread per submission (a fixed pool below its core size, a thread-per-task
    // executor) runs each task on its own thread; other pools may reuse one.
    public static List<String> threadNames(ExecutorService pool, int tasks)
            throws InterruptedException, ExecutionException, TimeoutException {
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < tasks; i++) {
            futures.add(pool.submit(() -> Thread.currentThread().getName()));
        }
        List<String> names = new ArrayList<>();
        for (Future<String> future : futures) {
            names.add(future.get(DEFAULT_BOUND.toNanos(), TimeUnit.NANOSECONDS));
        }
        return names;
    }

    // A task that signals when it starts, then waits until released (at most MAX_BLOCK). It records the thread that
    // ran it and whether it was interrupted while waiting. Several tasks may share one release latch.
    public static final class BlockingTask implements Runnable, Callable<String> {

        public static final Duration MAX_BLOCK = Duration.ofSeconds(10);

        private final CountDownLatch started = new CountDownLatch(1);
        private final CountDownLatch interrupted = new CountDownLatch(1);
        private final CountDownLatch release;
        private volatile String threadName;

        public BlockingTask() {
            this(new CountDownLatch(1));
        }

        public BlockingTask(CountDownLatch release) {
            this.release = release;
        }

        @Override
        public String call() throws InterruptedException {
            threadName = Thread.currentThread().getName();
            started.countDown();
            try {
                if (!release.await(MAX_BLOCK.toNanos(), TimeUnit.NANOSECONDS)) {
                    throw new IllegalStateException("never released within " + MAX_BLOCK);
                }
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
            return threadName;
        }

        @Override
        public void run() {
            try {
                call();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        public void release() {
            release.countDown();
        }

        public boolean hasStarted() {
            return started.getCount() == 0;
        }

        public void awaitStarted() throws InterruptedException {
            awaitOrFail(started, "start");
        }

        public void awaitInterrupted() throws InterruptedException {
            awaitOrFail(interrupted, "be interrupted");
        }

        public boolean wasInterrupted() {
            return interrupted.getCount() == 0;
        }

        public String threadName() {
            return threadName;
        }

        private static void awaitOrFail(CountDownLatch latch, String what) throws InterruptedException {
            if (!latch.await(DEFAULT_BOUND.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new AssertionError("the task did not " + what + " within " + DEFAULT_BOUND);
            }
        }
    }
}
