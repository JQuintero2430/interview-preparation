package dev.interview.concurrency.m13.s04;

import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// Test-side pools for M13 §4: one daemon worker over an ArrayBlockingQueue of the given capacity, and a way to fill
// it with tasks that block on one release latch, so that the next execute() is rejected and every count is fixed.
final class SmallPools {

    private SmallPools() {}

    static ThreadPoolExecutor oneThread(int queueCapacity, RejectedExecutionHandler handler) {
        return new ThreadPoolExecutor(
                1,
                1,
                60,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                Thread.ofPlatform().name("small-", 1).daemon().factory(),
                handler);
    }

    // Occupies the single worker with a blocked task and fills the queue with blocked tasks: the pool is saturated.
    static BlockingTask saturate(ThreadPoolExecutor pool, CountDownLatch release) throws InterruptedException {
        BlockingTask running = new BlockingTask(release);
        pool.execute(running);
        running.awaitStarted();
        while (pool.getQueue().remainingCapacity() > 0) {
            pool.execute(new BlockingTask(release));
        }
        return running;
    }
}
