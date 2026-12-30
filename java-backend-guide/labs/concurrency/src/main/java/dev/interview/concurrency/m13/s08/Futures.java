package dev.interview.concurrency.m13.s08;

import java.util.List;
import java.util.concurrent.CompletableFuture;

// Turns a list of futures into a future of a list (M13 §8). allOf completes when every input has completed and
// carries no results (its value is null), so the results are read from the inputs afterwards: by then each join()
// returns at once. If any input fails, the returned future fails too, but only after all inputs have completed.
public final class Futures {

    private Futures() {}

    public static <T> CompletableFuture<List<T>> allAsList(List<CompletableFuture<T>> futures) {
        CompletableFuture<?>[] inputs = futures.toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(inputs)
                .thenApply(
                        allDone -> futures.stream().map(CompletableFuture::join).toList());
    }
}
