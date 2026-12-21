package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 11.2's alternative: the same buffer on a ReentrantLock with two Conditions, the design of
// ArrayBlockingQueue (module 12). Producers wait in notFull's wait set and consumers in notEmpty's, so one signal()
// wakes exactly one thread of the kind that can use the change. The loops stay: a Condition also permits spurious
// wake-ups, and a newcomer can take the slot or item before the signalled thread gets the lock back.
public final class ConditionBoundedBuffer<T> implements BlockingBuffer<T> {

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Condition notFull = lock.newCondition();
    private final ArrayDeque<T> items; // guarded by lock
    private final int capacity;

    public ConditionBoundedBuffer(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1: " + capacity);
        }
        this.capacity = capacity;
        this.items = new ArrayDeque<>(capacity);
    }

    @Override
    public void put(T item) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        lock.lockInterruptibly(); // throws, status cleared, if the caller is already interrupted
        try {
            while (items.size() == capacity) {
                notFull.await();
            }
            insert(item);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean offer(T item, Duration timeout) throws InterruptedException {
        Objects.requireNonNull(item, "item");
        long nanos = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            while (items.size() == capacity) {
                if (nanos <= 0) {
                    return false;
                }
                nanos = notFull.awaitNanos(nanos); // returns the time left, so the loop needs no clock of its own
            }
            insert(item);
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public T take() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (items.isEmpty()) {
                notEmpty.await();
            }
            return remove();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<T> poll(Duration timeout) throws InterruptedException {
        long nanos = timeout.toNanos();
        lock.lockInterruptibly();
        try {
            while (items.isEmpty()) {
                if (nanos <= 0) {
                    return Optional.empty();
                }
                nanos = notEmpty.awaitNanos(nanos);
            }
            return Optional.of(remove());
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int size() {
        lock.lock();
        try {
            return items.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean isEmpty() {
        return size() == 0;
    }

    @Override
    public int capacity() {
        return capacity;
    }

    // Call only while holding lock. One item enables at most one consumer, and every notEmpty waiter is a consumer.
    private void insert(T item) {
        items.addLast(item);
        notEmpty.signal();
    }

    // Call only while holding lock. One free slot enables at most one producer.
    private T remove() {
        T item = items.removeFirst();
        notFull.signal();
        return item;
    }
}
