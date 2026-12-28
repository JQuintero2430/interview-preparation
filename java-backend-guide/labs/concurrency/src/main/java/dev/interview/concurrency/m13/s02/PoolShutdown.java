package dev.interview.concurrency.m13.s02;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// The two-phase shutdown of the ExecutorService Javadoc (M13 §2), with two additions: the tasks shutdownNow returns
// are cancelled, because their futures would otherwise never complete, and the caller learns what happened instead
// of reading a line on System.err.
public final class PoolShutdown {

    private PoolShutdown() {}

    public static ShutdownReport shutdownGracefully(ExecutorService pool, Duration grace, Duration afterInterrupt) {
        pool.shutdown(); // phase 1: no new tasks; running and queued tasks go on
        try {
            if (pool.awaitTermination(grace.toNanos(), TimeUnit.NANOSECONDS)) {
                return new ShutdownReport(true, false, List.of());
            }
            List<Runnable> neverStarted = stopNow(pool); // phase 2: interrupt running tasks, drain the queue
            boolean terminated = pool.awaitTermination(afterInterrupt.toNanos(), TimeUnit.NANOSECONDS);
            return new ShutdownReport(terminated, true, neverStarted);
        } catch (InterruptedException e) {
            List<Runnable> neverStarted = stopNow(pool); // the caller is being stopped too: do not keep waiting
            Thread.currentThread().interrupt(); // re-assert, so the caller's own code sees it
            return new ShutdownReport(pool.isTerminated(), true, neverStarted);
        }
    }

    private static List<Runnable> stopNow(ExecutorService pool) {
        List<Runnable> neverStarted = pool.shutdownNow();
        for (Runnable task : neverStarted) {
            if (task instanceof Future<?> future) { // a submitted task is a FutureTask: complete its Future
                future.cancel(false);
            }
        }
        return neverStarted;
    }
}
