package dev.interview.concurrency.m11.s07;

import java.util.ArrayDeque;
import java.util.Objects;

// The classic producer-consumer bounded buffer, built only on one object's monitor (M11 §7). put waits while the
// buffer is full and take while it is empty. Producers and consumers wait on the same monitor for two different
// conditions, so every state change uses notifyAll: a notify could wake a thread of the wrong kind and leave the
// one that could proceed asleep. Production code uses a BlockingQueue instead (12).
public final class GuardedBuffer<T> {

    private final Object lock = new Object();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public GuardedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        synchronized (lock) {
            while (items.size() == capacity) { // full: wait for a take
                lock.wait();
            }
            items.addLast(item);
            lock.notifyAll(); // the buffer is no longer empty
        }
    }

    public T take() throws InterruptedException {
        synchronized (lock) {
            while (items.isEmpty()) { // empty: wait for a put
                lock.wait();
            }
            T item = items.removeFirst();
            lock.notifyAll(); // the buffer is no longer full
            return item;
        }
    }

    public int size() {
        synchronized (lock) {
            return items.size();
        }
    }
}
