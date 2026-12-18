package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;

// The anti-pattern of the §6 Production scenario: the whole method is synchronized, so the lock is held during the
// remote call. While one thread waits for the source, every other caller, for any currency pair, even one already
// cached, is BLOCKED on this object's monitor.
public final class LockedRateCache {

    private final Map<String, Long> microsByPair = new HashMap<>();
    private final RateSource source;

    public LockedRateCache(RateSource source) {
        this.source = source;
    }

    public synchronized long rate(String pair) {
        Long cached = microsByPair.get(pair);
        if (cached != null) {
            return cached;
        }
        long fetched = source.fetchMicros(pair); // remote call while holding the lock
        microsByPair.put(pair, fetched);
        return fetched;
    }
}
