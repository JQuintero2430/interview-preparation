package dev.interview.concurrency.m13.s08;

// A callback-style API, the shape of many older SDKs and messaging clients: the call returns at once and the answer
// arrives later, on a thread the library chooses, through one of the two callback methods (M13 §8).
@FunctionalInterface
public interface QuoteCallbackApi {

    void requestQuote(String symbol, Callback callback);

    interface Callback {
        void onQuote(long cents);

        void onError(Throwable error);
    }
}
