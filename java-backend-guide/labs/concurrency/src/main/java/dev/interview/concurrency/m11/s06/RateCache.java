package dev.interview.concurrency.m11.s06;

import java.util.HashMap;
import java.util.Map;

// The fix (M11 §6): the lock guards only the map, and the remote call runs with no lock held. Two threads that miss
// the same pair at once may both fetch it (the last write wins, harmless for a rate that both fetched), which is
// the price of never making a cached read wait for a remote call. Fetching once per key is computeIfAbsent's job
// (§5, 12).
public final class RateCache {

    private final Object lock = new Object();
    private final Map<String, Long> microsByPair = new HashMap<>();
    private final RateSource source;

    public RateCache(RateSource source) {
        this.source = source;
    }

    public long rate(String pair) {
        synchronized (lock) {
            Long cached = microsByPair.get(pair);
            if (cached != null) {
                return cached;
            }
        }
        long fetched = source.fetchMicros(pair); // no lock held here
        synchronized (lock) {
            microsByPair.put(pair, fetched);
        }
        return fetched;
    }
}
