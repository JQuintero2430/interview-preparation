package dev.interview.concurrency.m13.s09;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

// Child-JVM main for SmallCommonPoolTest (M13 §9). Run with -XX:ActiveProcessorCount=2, the common pool has one
// worker. The first supplyAsync blocks that worker on a latch (an unmanaged wait, so no compensating thread); the
// second is submitted while the first is blocked and records whether the latch had already been released when it
// started. Prints parallelism, both thread names and that flag.
public final class SmallCommonPoolProbe {

    private SmallCommonPoolProbe() {}

    public static void main(String[] args) throws InterruptedException {
        System.out.println("parallelism=" + ForkJoinPool.getCommonPoolParallelism());
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> {
            firstStarted.countDown();
            awaitQuietly(release);
            return Thread.currentThread().getName();
        });
        if (!firstStarted.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("the first task never started");
        }
        CompletableFuture<String> second = CompletableFuture.supplyAsync(
                () -> Thread.currentThread().getName() + " released=" + (release.getCount() == 0));
        release.countDown();

        System.out.println("first=" + first.orTimeout(10, TimeUnit.SECONDS).join());
        System.out.println("second=" + second.orTimeout(10, TimeUnit.SECONDS).join());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
