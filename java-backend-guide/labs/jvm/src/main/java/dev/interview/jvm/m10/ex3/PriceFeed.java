package dev.interview.jvm.m10.ex3;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// A publish-subscribe registry of price listeners, the kind of object a service keeps for its whole life (here, in a
// static field of the child main). subscribe() adds a listener and returns the handle that removes it; a caller that
// drops the handle leaves the listener, and everything the listener references, reachable from the feed for as long
// as the feed lives.
public final class PriceFeed {

    private final Set<PriceListener> listeners = ConcurrentHashMap.newKeySet();

    public Subscription subscribe(PriceListener listener) {
        listeners.add(listener);
        return new Subscription(this, listener);
    }

    public void publish(String sku, long cents) {
        listeners.forEach(listener -> listener.onPrice(sku, cents));
    }

    public int listenerCount() {
        return listeners.size();
    }

    // The handle that ends a subscription. Closing twice is harmless: removing an absent listener changes nothing.
    public record Subscription(PriceFeed feed, PriceListener listener) implements AutoCloseable {

        @Override
        public void close() {
            feed.listeners.remove(listener);
        }
    }
}
