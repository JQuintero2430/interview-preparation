package dev.interview.concurrency.m13.s01;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

// Child-JVM main for SubmitVsExecuteTest: a task given to execute() on a pool built with the default thread factory
// throws. Nobody installed a handler, so the JVM's default one prints the exception with the worker's name.
public final class UnnamedPoolProbe {

    private static volatile Thread failedWorker;

    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        pool.execute(() -> {
            failedWorker = Thread.currentThread();
            throw new IllegalStateException("boom");
        });
        String next = pool.submit(() -> Thread.currentThread().getName()).get(10, TimeUnit.SECONDS);
        failedWorker.join(Duration.ofSeconds(10)); // the handler has printed once the failed worker has ended
        System.out.println("next task ran on " + next);
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);
    }
}
