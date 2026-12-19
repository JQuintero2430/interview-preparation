package dev.interview.concurrency.m11.s12;

import java.util.concurrent.ConcurrentHashMap;

// "Delegate" (M11 §12): the only state is a ConcurrentHashMap, and each public method is one call that the map
// performs atomically (merge is atomic by contract), so this class adds no lock of its own. The delegation works only
// because no method combines two map calls.
public final class ViewCounts {

    private final ConcurrentHashMap<String, Long> views = new ConcurrentHashMap<>();

    public void record(String page) {
        views.merge(page, 1L, Long::sum);
    }

    public long viewsOf(String page) {
        return views.getOrDefault(page, 0L);
    }
}
