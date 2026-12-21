package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;

// Exercise 11.2's solution: a bounded FIFO buffer built only on one private object's monitor (M11 §6, §7). Producers
// wait for "not full" and consumers for "not empty" in the same wait set, so every wait sits in a while loop that
// re-tests its own condition, and every change of state calls notifyAll: a notify could wake a thread of the wrong
// kind and strand the one that could proceed. A caller whose interrupt status is set, or who is interrupted while it
// waits, gets InterruptedException and leaves the buffer as it was.
public final class BoundedBuffer<T> implements BlockingBuffer<T> {

    private static final long NANOS_PER_MILLI = 1_000_000;

    private final Object lock = new Object();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public BoundedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    @Override
    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.size() == capacity) { // full: wait for a take
                lock.wait();
            }
            insert(item);
        }
    }

    @Override
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.size() == capacity) { // the condition first: space that arrived just in time is used
                if (!waitUntil(deadline)) {
                    return false;
                }
            }
            insert(item);
            return true;
        }
    }

    @Override
    public T take() throws InterruptedException {
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.isEmpty()) { // empty: wait for a put
                lock.wait();
            }
            return remove();
        }
    }

    @Override
    public Optional<T> poll(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (lock) {
            refuseIfInterrupted();
            while (items.isEmpty()) {
                if (!waitUntil(deadline)) {
                    return Optional.empty();
                }
            }
            return Optional.of(remove());
        }
    }

    @Override
    public int size() {
        synchronized (lock) {
            return items.size();
        }
    }

    @Override
    public boolean isEmpty() {
        synchronized (lock) {
            return items.isEmpty();
        }
    }

    @Override
    public int capacity() {
        return capacity;
    }

    // Call only while holding lock. Waits until notified, woken for another reason, or the deadline; returns false,
    // without waiting, once the deadline has passed. The caller's loop re-tests its condition after every return.
    private boolean waitUntil(long deadline) throws InterruptedException {
        long leftNanos = deadline - System.nanoTime();
        if (leftNanos <= 0) {
            return false;
        }
        // wait(millis, nanos) rounds a partial millisecond up, so this never becomes wait(0), which means "forever".
        lock.wait(leftNanos / NANOS_PER_MILLI, (int) (leftNanos % NANOS_PER_MILLI));
        return true;
    }

    // Call only while holding lock.
    private void insert(T item) {
        items.addLast(item);
        lock.notifyAll(); // the buffer is no longer empty: wake every waiter, each re-tests its own condition
    }

    // Call only while holding lock.
    private T remove() {
        T item = items.removeFirst();
        lock.notifyAll(); // the buffer is no longer full
        return item;
    }

    // The convention of the JDK's blocking methods: a caller that is already interrupted is refused before anything
    // changes, even when it would not have to wait. Thread.interrupted() clears the status the exception now carries.
    private static void refuseIfInterrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("interrupted before the buffer operation");
        }
    }
}
