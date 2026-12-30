package dev.interview.concurrency.m13.s08;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

// Adapts the callback API to a CompletionStage (M13 §8). The future is created incomplete, the callbacks complete it
// with the value or the error, and the caller gets a minimal stage: it can attach stages and convert it with
// toCompletableFuture(), but it cannot complete the adapter's future itself.
public final class AsyncQuotes {

    private final QuoteCallbackApi api;

    public AsyncQuotes(QuoteCallbackApi api) {
        this.api = Objects.requireNonNull(api);
    }

    public CompletionStage<Long> quote(String symbol) {
        CompletableFuture<Long> result = new CompletableFuture<>();
        api.requestQuote(symbol, new QuoteCallbackApi.Callback() {
            @Override
            public void onQuote(long cents) {
                result.complete(cents);
            }

            @Override
            public void onError(Throwable error) {
                result.completeExceptionally(error);
            }
        });
        return result.minimalCompletionStage();
    }
}
