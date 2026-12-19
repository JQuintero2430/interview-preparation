package dev.interview.concurrency.m11.s12;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

// "Don't share" by thread confinement (M11 §12): a plain HashMap, which is not thread-safe, owned by one thread. Any
// thread may call record or snapshot; both only submit a task to a single-thread executor, and only those tasks touch
// the map. The executor runs its tasks one at a time, and submitting a task happens-before the task runs, so the map
// needs no lock. No task here can throw, so the owner thread is never replaced.
public final class ConfinedTally implements AutoCloseable {

    private final ExecutorService owner = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("tally-owner").daemon(true).factory());
    private final Map<String, Long> counts = new HashMap<>(); // touched only by tasks running on owner

    public void record(String key) {
        owner.execute(() -> counts.merge(key, 1L, Long::sum));
    }

    // Runs after every record call that returned before this call, because the executor runs tasks in order.
    public Map<String, Long> snapshot(Duration timeout)
            throws InterruptedException, ExecutionException, TimeoutException {
        return owner.submit(() -> Map.copyOf(counts)).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        owner.close();
    }
}
