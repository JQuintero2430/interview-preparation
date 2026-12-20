package dev.interview.concurrency.m11.outputs;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

// Q11.20: a price cache that one warm-up thread fills and request threads read, with no volatile and no lock around
// the map. Correct only because of one documented edge: actions before countDown() happen-before actions after a
// successful return from await() (CountDownLatch Javadoc), and because nobody writes the map after the count-down.
public final class Q11_20 {

    private Q11_20() {}

    public static final class WarmCache {

        private final CountDownLatch warmed = new CountDownLatch(1);
        // Written only before countDown(), read only after await().
        private final Map<String, Integer> prices = new HashMap<>();

        public void warm(Map<String, Integer> source) {
            prices.putAll(source);
            warmed.countDown(); // the release: every write above happens-before a reader's return from await()
        }

        public Integer price(String sku) throws InterruptedException {
            warmed.await(); // the acquire
            return prices.get(sku);
        }

        public int size() throws InterruptedException {
            warmed.await();
            return prices.size();
        }
    }
}
