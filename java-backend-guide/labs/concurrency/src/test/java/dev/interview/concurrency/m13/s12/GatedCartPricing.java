package dev.interview.concurrency.m13.s12;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// A fake CartPricing for §12's tests. Every cart has two items priced 10 each, so every total is 20. `items` waits
// until `arrivals` carts are inside it at the same time (at most 10 s), which makes "every cart thread is busy before
// any price task is submitted" a fact instead of a race; with arrivals = 0 it never waits.
final class GatedCartPricing implements CartPricing {

    static final long TOTAL_PER_CART = 20;

    private final CountDownLatch arrived;
    private final Set<Thread> cartThreads = ConcurrentHashMap.newKeySet();

    GatedCartPricing(int arrivals) {
        this.arrived = new CountDownLatch(arrivals);
    }

    @Override
    public List<String> items(String cartId) {
        cartThreads.add(Thread.currentThread());
        arrived.countDown();
        try {
            if (!arrived.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the other carts never arrived");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while loading " + cartId, e);
        }
        return List.of(cartId + "-a", cartId + "-b");
    }

    @Override
    public long price(String item) {
        return 10;
    }

    Set<Thread> cartThreads() {
        return Set.copyOf(cartThreads);
    }
}
