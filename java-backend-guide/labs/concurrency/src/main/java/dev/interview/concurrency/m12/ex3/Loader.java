package dev.interview.concurrency.m12.ex3;

// Exercise 12.3: the slow work that Memoizer runs at most once per key at a time, such as a database query or a remote
// call. It runs on the thread of the caller that missed, outside any ConcurrentHashMap method, so it may take seconds
// and may ask the same Memoizer for other keys. Returning null counts as a failed load: nothing is cached.
@FunctionalInterface
public interface Loader<K, V> {

    V load(K key) throws Exception;
}
