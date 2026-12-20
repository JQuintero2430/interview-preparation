package dev.interview.concurrency.m11.outputs;

import java.util.ArrayDeque;
import java.util.Objects;

// Q11.18: BROKEN on purpose. A bounded buffer whose guarded blocks test their condition with if instead of while.
// A thread woken by notifyAll (or spuriously) does not re-check, so a consumer can take from an empty buffer and a
// producer can overfill a full one. The fix is §7's GuardedBuffer: the same class with while.
public final class Q11_18 {

    private Q11_18() {}

    public static final class IfBuffer<T> {

        private final Object lock = new Object();
        private final ArrayDeque<T> items; // guarded by lock
        private final int capacity;

        public IfBuffer(int capacity) {
            this.capacity = capacity;
            this.items = new ArrayDeque<>(capacity);
        }

        public void put(T item) throws InterruptedException {
            Objects.requireNonNull(item, "item");
            synchronized (lock) {
                if (items.size() == capacity) { // BUG: checked once, before waiting
                    lock.wait();
                }
                items.addLast(item);
                lock.notifyAll();
            }
        }

        public T take() throws InterruptedException {
            synchronized (lock) {
                if (items.isEmpty()) { // BUG: checked once, before waiting
                    lock.wait();
                }
                T item = items.removeFirst(); // NoSuchElementException when another consumer got there first
                lock.notifyAll();
                return item;
            }
        }

        public int size() {
            synchronized (lock) {
                return items.size();
            }
        }
    }
}
