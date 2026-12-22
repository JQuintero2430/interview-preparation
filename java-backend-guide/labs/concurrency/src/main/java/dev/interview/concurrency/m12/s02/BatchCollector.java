package dev.interview.concurrency.m12.s02;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

// M12 §2: request threads add items, one flusher takes them in batches (for example rows for one bulk insert). Two
// kinds of thread wait for two different things, so the lock has two Conditions: producers wait in spaceFree while
// the buffer is full, the flusher waits in batchReady until a full batch is pending or its time is up. Every await
// sits in a loop that re-checks the state, because a wake-up is a hint, not a promise.
public final class BatchCollector<T> {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition spaceFree = lock.newCondition(); // producers wait here
    private final Condition batchReady = lock.newCondition(); // the flusher waits here
    private final List<T> pending; // guarded by lock
    private final int batchSize;
    private final int capacity;

    public BatchCollector(int batchSize, int capacity) {
        if (batchSize < 1 || capacity < batchSize) {
            throw new IllegalArgumentException("need 1 <= batchSize <= capacity: " + batchSize + ", " + capacity);
        }
        this.batchSize = batchSize;
        this.capacity = capacity;
        this.pending = new ArrayList<>(capacity);
    }

    public void add(T item) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (pending.size() == capacity) {
                spaceFree.await(); // releases the lock while waiting, holds it again on return
            }
            pending.add(item);
            if (pending.size() == batchSize) {
                batchReady.signal(); // one flusher can use a full batch: wake one, and only a flusher
            }
        } finally {
            lock.unlock();
        }
    }

    // Waits until a full batch is pending or maxWait has passed, then takes everything pending (possibly nothing).
    public List<T> nextBatch(Duration maxWait) throws InterruptedException {
        long nanos = maxWait.toNanos();
        lock.lockInterruptibly();
        try {
            while (pending.size() < batchSize && nanos > 0) {
                nanos = batchReady.awaitNanos(nanos); // returns the time left, so the loop needs no clock
            }
            List<T> batch = List.copyOf(pending);
            pending.clear();
            spaceFree.signalAll(); // many slots freed at once: every waiting producer may proceed
            return batch;
        } finally {
            lock.unlock();
        }
    }

    public int pending() {
        lock.lock();
        try {
            return pending.size();
        } finally {
            lock.unlock();
        }
    }
}
