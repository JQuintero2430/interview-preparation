package dev.interview.concurrency.m13.s02;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

// Child-JVM main for CloseTest (M13 §2): a task calls close() on its own pool. close() waits until the pool has
// terminated, which needs this very task to end, so it waits for itself. The pool's threads are daemons, so the
// JVM can exit when main returns while the task is still waiting.
public final class SelfClosingPoolProbe {

    static final Duration BOUND = Duration.ofSeconds(1);

    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(
                1, Thread.ofPlatform().name("self-", 1).daemon().factory());
        CountDownLatch closeReturned = new CountDownLatch(1);
        pool.execute(() -> {
            pool.close();
            closeReturned.countDown();
        });

        boolean returned = closeReturned.await(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        System.out.println("close returned within the bound: " + returned);
        System.out.println("pool shut down: " + pool.isShutdown() + ", terminated: " + pool.isTerminated());

        // shutdownNow interrupts the waiting task: close() calls shutdownNow itself and goes back to waiting.
        pool.shutdownNow();
        returned = closeReturned.await(BOUND.toMillis(), TimeUnit.MILLISECONDS);
        System.out.println("after shutdownNow, close returned within the bound: " + returned);
    }
}
