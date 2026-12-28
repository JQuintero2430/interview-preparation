package dev.interview.concurrency.m12.ex4;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// Exercise 12.4: where accepted items wait for a consumer. The queue has capacity + consumers slots, and a Semaphore
// hands out only the first capacity of them, one per item: a producer waits for a permit (the back-pressure), and the
// last consumers slots stay free for the stop messages, so close() never waits. A short lock makes "check that the
// inbox is open, then enqueue an item" and "close, then enqueue the stops" exclusive, so no item can ever land behind
// a stop; nothing blocks while it is held. A consumer's take releases the item's permit.
final class Inbox<T> {

    sealed interface Message<T> permits Work, Stop {}

    record Work<T>(T item) implements Message<T> {}

    record Stop<T>() implements Message<T> {}

    enum Admission {
        ACCEPTED,
        FULL,
        CLOSED
    }

    private final BlockingQueue<Message<T>> queue;
    private final Semaphore freeSlots;
    private final ReentrantLock admission = new ReentrantLock();
    private final int stops;
    private volatile boolean open = true; // written only while holding admission

    Inbox(int capacity, int consumers) {
        this.queue = new ArrayBlockingQueue<>(capacity + consumers);
        this.freeSlots = new Semaphore(capacity);
        this.stops = consumers;
    }

    // Waits for a free slot. A producer that is still waiting when the inbox closes gets CLOSED at once: close()
    // releases one extra permit, and every producer that wakes to find the inbox closed gives its permit back, which
    // wakes the next one.
    Admission put(T item) throws InterruptedException {
        if (!open) {
            return Admission.CLOSED;
        }
        freeSlots.acquire();
        return enqueue(item);
    }

    Admission offer(T item, Duration timeout) throws InterruptedException {
        if (!open) {
            return Admission.CLOSED;
        }
        if (!freeSlots.tryAcquire(timeout.toNanos(), TimeUnit.NANOSECONDS)) {
            return Admission.FULL;
        }
        return enqueue(item);
    }

    Message<T> take() throws InterruptedException {
        Message<T> message = queue.take();
        if (message instanceof Work) {
            freeSlots.release();
        }
        return message;
    }

    // Enqueues one stop per consumer behind every accepted item. Returns false if the inbox was already closed.
    boolean close() {
        admission.lock();
        try {
            if (!open) {
                return false;
            }
            open = false;
            for (int i = 0; i < stops; i++) {
                queue.add(new Stop<>()); // one of the reserved slots: never full
            }
            freeSlots.release(); // wakes a waiting producer, which sees CLOSED and passes the permit on
            return true;
        } finally {
            admission.unlock();
        }
    }

    // Removes everything still queued, without waiting, and returns the items in queue order; the stops are dropped.
    List<T> drainItems() {
        List<Message<T>> drained = new ArrayList<>();
        queue.drainTo(drained);
        List<T> items = new ArrayList<>(drained.size());
        for (Message<T> message : drained) {
            if (message instanceof Work<T>(T item)) {
                items.add(item);
            }
        }
        freeSlots.release(items.size()); // wakes producers still waiting for a slot, so they see CLOSED
        return items;
    }

    boolean isOpen() {
        return open;
    }

    // Messages waiting in the queue: the accepted items not yet taken, plus the stops after close.
    int size() {
        return queue.size();
    }

    private Admission enqueue(T item) {
        admission.lock();
        try {
            if (!open) {
                freeSlots.release(); // closed while this producer waited: give the slot back
                return Admission.CLOSED;
            }
            queue.add(new Work<>(item)); // this producer holds a permit, so a work slot is free
            return Admission.ACCEPTED;
        } finally {
            admission.unlock();
        }
    }
}
