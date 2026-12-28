package dev.interview.concurrency.m12.ex3;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;

// Exercise 12.3's solution: a read-through memoizer that loads each key at most once at a time. The map holds one
// placeholder future per key. The first caller to miss installs its future with putIfAbsent and runs the loader on
// its own thread, outside every map method, so no bin lock is held while the load runs (M12 §8); every other caller
// for that key waits on the same future. A failed load removes exactly its own future (remove(key, future)), so it is
// never cached and never removes a newer entry; a successful load writes nothing to the map at all, so a load that
// was invalidated while it ran cannot put its stale value back.
public final class Memoizer<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> entries = new ConcurrentHashMap<>();
    private final Loader<K, V> loader;
    private final LoadMetrics metrics = new LoadMetrics();

    public Memoizer(Loader<K, V> loader) {
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    // Returns the value for key, loading it on this thread if no entry exists. LoadException: the load this call ran
    // or waited for failed (cause attached). InterruptedException: interrupted while waiting for another caller's load.
    public V get(K key) throws LoadException, InterruptedException {
        CompletableFuture<V> existing = entries.get(key);
        if (existing != null) {
            metrics.hit();
            return await(key, existing);
        }
        CompletableFuture<V> mine = new CompletableFuture<>();
        CompletableFuture<V> raced = entries.putIfAbsent(key, mine);
        if (raced != null) {
            metrics.hit();
            return await(key, raced);
        }
        metrics.miss();
        return load(key, mine);
    }

    // Drops the entry, finished or still loading. Callers already waiting keep the old load's result; the next get
    // loads again. The old load, when it finishes, does not touch the map.
    public void invalidate(K key) {
        entries.remove(key);
    }

    public boolean contains(K key) {
        return entries.containsKey(key);
    }

    public LoadMetrics metrics() {
        return metrics;
    }

    private V load(K key, CompletableFuture<V> mine) throws LoadException {
        try {
            V value = Objects.requireNonNull(loader.load(key), "the loader returned null");
            mine.complete(value);
            return value;
        } catch (Exception e) {
            fail(key, mine, e);
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt(); // the loader was interrupted: keep the status for the caller
            }
            throw new LoadException(key, e);
        } catch (Error e) {
            fail(key, mine, e); // waiters must not wait forever for a future nobody will complete
            throw e;
        }
    }

    // Remove before completing: a waiter that sees the failure and calls get again starts a new load instead of
    // finding the failed future still in the map.
    private void fail(K key, CompletableFuture<V> mine, Throwable cause) {
        entries.remove(key, mine);
        metrics.loadFailed();
        mine.completeExceptionally(new LoadFailure(cause));
    }

    private V await(K key, CompletableFuture<V> future) throws LoadException, InterruptedException {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new LoadException(key, e.getCause().getCause()); // unwrap the LoadFailure: the loader's own exception
        }
    }

    // What a failed future holds instead of the loader's exception. CompletableFuture.get rethrows a stored
    // CancellationException as it is and unwraps a CompletionException, so storing the loader's exception directly
    // would
    // give waiters a different exception from the one the loader's caller gets. This private type reaches await
    // unchanged, inside the ExecutionException.
    private static final class LoadFailure extends RuntimeException {
        LoadFailure(Throwable cause) {
            super(null, cause, false, false);
        }
    }
}
