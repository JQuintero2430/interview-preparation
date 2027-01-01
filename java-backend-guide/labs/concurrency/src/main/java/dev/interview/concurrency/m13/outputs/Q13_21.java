package dev.interview.concurrency.m13.outputs;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

// Q13.21: one failure travels down a chain. The supplier throws; the thenApply after it never runs; whenComplete,
// exceptionally and handle each see the failure in their own form; join(), get() and exceptionNow() report it in
// three different shapes. The last two lines show that a handler attached to a future completed by
// completeExceptionally sees the raw exception, and one attached a stage later sees it wrapped.
public final class Q13_21 {

    private Q13_21() {}

    public static void main(String[] args) throws Exception {
        AtomicInteger applied = new AtomicInteger();
        AtomicReference<String> whenCompleteSaw = new AtomicReference<>();
        AtomicReference<String> exceptionallySaw = new AtomicReference<>();

        try (ExecutorService pricing = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("pricing-", 1).factory())) {
            CompletableFuture<Integer> price = CompletableFuture.supplyAsync(
                    () -> {
                        throw new IllegalStateException("pricing down");
                    },
                    pricing);
            CompletableFuture<Integer> taxed = price.thenApply(cents -> {
                applied.incrementAndGet();
                return cents * 121 / 100;
            });
            CompletableFuture<Integer> logged = taxed.whenComplete(
                    (cents, failure) -> whenCompleteSaw.set("value=" + cents + ", failure=" + describe(failure)));
            CompletableFuture<Integer> recovered = logged.exceptionally(failure -> {
                exceptionallySaw.set(describe(failure));
                return -1;
            });
            CompletableFuture<String> handled =
                    taxed.handle((cents, failure) -> "handle saw value=" + cents + ", failure=" + describe(failure));

            System.out.println(
                    "recovered.join() = " + recovered.join() + ", thenApply ran " + applied.get() + " times");
            System.out.println("whenComplete saw " + whenCompleteSaw.get() + "; its own future failed: "
                    + logged.isCompletedExceptionally());
            System.out.println("exceptionally saw " + exceptionallySaw.get());
            System.out.println(handled.join());
            try {
                taxed.join();
            } catch (RuntimeException e) {
                System.out.println("join() threw " + describe(e));
            }
            try {
                taxed.get();
            } catch (ExecutionException e) {
                System.out.println("get() threw " + describe(e));
            }
            System.out.println("exceptionNow() returned " + taxed.exceptionNow());
        }

        CompletableFuture<String> rejected = new CompletableFuture<>();
        rejected.completeExceptionally(new IllegalArgumentException("unknown sku"));
        System.out.println("on the failed future itself, exceptionally saw "
                + rejected.exceptionally(Q13_21::describe).join());
        System.out.println("one stage later, exceptionally saw "
                + rejected.thenApply(String::strip)
                        .exceptionally(Q13_21::describe)
                        .join());
    }

    private static String describe(Throwable failure) {
        if (failure == null) {
            return "null";
        }
        if (failure.getCause() == null) {
            return failure.toString();
        }
        return failure.getClass().getSimpleName() + " caused by " + failure.getCause();
    }
}
