package dev.interview.concurrency.m11.ex2;

import java.time.Duration;
import java.util.Optional;

// The contract of Exercise 11.2: a fixed-capacity FIFO buffer between producer and consumer threads. put and take
// wait as long as they must; offer and poll wait at most the timeout. Every waiting method throws
// InterruptedException, and a call that throws it has not changed the buffer. Null items are refused.
public interface BlockingBuffer<T> {

    void put(T item) throws InterruptedException;

    // true if the item was added within the timeout, false if the buffer stayed full until the time was up.
    boolean offer(T item, Duration timeout) throws InterruptedException;

    T take() throws InterruptedException;

    // The head item if one arrived within the timeout, empty if the buffer stayed empty until the time was up.
    Optional<T> poll(Duration timeout) throws InterruptedException;

    int size();

    boolean isEmpty();

    int capacity();
}
