package dev.interview.concurrency.m13.outputs;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Q13.08 (bug hunt): the report service's pool as it was reviewed, and two fixes. Q13OutputsTest demonstrates the bug
// (one thread, every other task queued) and what each fix changes.
public final class Q13_08 {

    private Q13_08() {}

    // Under review: "one thread when it is quiet, up to 50 when it gets busy".
    public static ThreadPoolExecutor reportPool() {
        return new ThreadPoolExecutor(
                1,
                50,
                60,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                Thread.ofPlatform().name("report-", 1).factory());
    }

    // Fix 1: the number of threads you want is the core size, the queue is bounded, and idle threads may leave.
    public static ThreadPoolExecutor fixedReportPool(int threads, int queueCapacity) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                threads,
                threads,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("report-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    // Fix 2: keep a small core, but bound the queue, so that a burst which fills it grows the pool up to the maximum.
    public static ThreadPoolExecutor burstReportPool(int core, int max, int queueCapacity) {
        return new ThreadPoolExecutor(
                core,
                max,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("report-", 1).factory(),
                new ThreadPoolExecutor.AbortPolicy());
    }
}
