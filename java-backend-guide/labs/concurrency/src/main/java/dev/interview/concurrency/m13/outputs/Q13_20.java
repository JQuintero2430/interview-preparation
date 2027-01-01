package dev.interview.concurrency.m13.outputs;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

// Q13.20: which thread runs each stage. Every stage returns the name of the thread that ran it, and main prints the
// names after joining, so the printing order never depends on the pool. Only the two deterministic non-async cases
// are shown (the source already complete; the stage registered before a known thread completes the source): when
// registration and completion race, either thread may run the stage.
public final class Q13_20 {

    private static final Function<Object, String> THREAD =
            ignored -> Thread.currentThread().getName();

    private Q13_20() {}

    public static void main(String[] args) throws Exception {
        try (ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).factory())) {
            CompletableFuture<String> completed = CompletableFuture.completedFuture("sku-1");
            System.out.println("1 thenApply on a completed future: "
                    + completed.thenApply(THREAD).join());

            CompletableFuture<String> pending = new CompletableFuture<>();
            CompletableFuture<String> onCompleter = pending.thenApply(THREAD);
            Thread.ofPlatform()
                    .name("completer")
                    .start(() -> pending.complete("sku-1"))
                    .join();
            System.out.println("2 thenApply, then complete() from another thread: " + onCompleter.join());

            CountDownLatch registered = new CountDownLatch(1);
            CompletableFuture<String> running = CompletableFuture.supplyAsync(
                    () -> {
                        await(registered); // the supplier cannot finish before the stage below is registered
                        return "sku-1";
                    },
                    pricing);
            CompletableFuture<String> onPool = running.thenApply(THREAD);
            registered.countDown();
            System.out.println("3 thenApply on a running supplyAsync: " + onPool.join());

            running.join();
            System.out.println("4 thenApply on the same future after join(): "
                    + running.thenApply(THREAD).join());

            System.out.println("5 thenApplyAsync without an executor: "
                    + completed.thenApplyAsync(THREAD).join());
            System.out.println("6 thenApplyAsync with the pricing executor: "
                    + completed.thenApplyAsync(THREAD, pricing).join());
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
