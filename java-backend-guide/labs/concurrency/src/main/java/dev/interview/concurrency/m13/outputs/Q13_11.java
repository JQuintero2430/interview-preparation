package dev.interview.concurrency.m13.outputs;

import dev.interview.concurrency.m13.s04.SheddingPolicy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Q13.11 (production scenario): the executor for partner calls before and after the incident. Q13OutputsTest shows the
// cached pool starting one thread per blocked call, and the bounded pool holding its size, queueing up to its
// capacity and shedding (counting and cancelling) the rest.
public final class Q13_11 {

    private Q13_11() {}

    // Before: "a cached pool reuses idle threads, so it is cheap".
    public static ExecutorService partnerCallsBefore() {
        return Executors.newCachedThreadPool(
                Thread.ofPlatform().name("partner-calls-", 1).factory());
    }

    // After: at most maxConcurrentCalls threads (the partner's concurrency quota), a queue sized from the latency
    // budget, and every call beyond both shed by a policy that counts it and cancels its Future (M13 §4).
    public static ThreadPoolExecutor partnerCallsAfter(int maxConcurrentCalls, int queueCapacity, SheddingPolicy shed) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                maxConcurrentCalls,
                maxConcurrentCalls,
                30,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("partner-calls-", 1).factory(),
                shed);
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
}
