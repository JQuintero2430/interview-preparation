package dev.interview.concurrency.m12.s08;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// M12 §8: a page-view counter shared by every request thread. merge() is one atomic read-modify-write per key: the
// map locks only the bin of that key (or CASes a new node into an empty bin), so no increment is lost and requests
// for different pages rarely meet.
public final class PageViews {

    private final ConcurrentHashMap<String, Long> views = new ConcurrentHashMap<>();

    public void record(String page) {
        views.merge(page, 1L, Long::sum);
    }

    public long viewsOf(String page) {
        return views.getOrDefault(page, 0L);
    }

    // A copy built from a weakly consistent traversal: exact once writers have stopped, otherwise each count is a
    // value the map held at some moment during the copy, not one consistent view of all pages.
    public Map<String, Long> snapshot() {
        return Map.copyOf(views);
    }
}
