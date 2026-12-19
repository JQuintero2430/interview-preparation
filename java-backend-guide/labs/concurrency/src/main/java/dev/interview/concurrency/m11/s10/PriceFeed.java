package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// A price feed that, like many event buses, replays the latest price to a new subscriber at once, on the caller's
// thread, inside subscribe (M11 §10). That replay is what turns a constructor that subscribes "this" into a call on an
// object whose constructor has not finished.
public final class PriceFeed {

    private final List<PriceListener> listeners = new CopyOnWriteArrayList<>();
    private volatile long latestPriceInCents;

    public PriceFeed(long initialPriceInCents) {
        latestPriceInCents = initialPriceInCents;
    }

    public void subscribe(PriceListener listener) {
        listeners.add(listener);
        listener.onPrice(latestPriceInCents); // synchronous replay, before subscribe returns
    }

    // Called by one feed thread.
    public void publish(long priceInCents) {
        latestPriceInCents = priceInCents;
        listeners.forEach(listener -> listener.onPrice(priceInCents));
    }
}
