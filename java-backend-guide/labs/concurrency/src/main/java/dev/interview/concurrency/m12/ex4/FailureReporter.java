package dev.interview.concurrency.m12.ex4;

// Exercise 12.4: where an item goes when its handler threw, such as a dead-letter table or a retry topic. Called on
// the consumer thread that failed the item, so it should be quick; if it throws, the consumer ignores that and lives
// on.
@FunctionalInterface
public interface FailureReporter<T> {

    void report(T item, Exception cause);
}
