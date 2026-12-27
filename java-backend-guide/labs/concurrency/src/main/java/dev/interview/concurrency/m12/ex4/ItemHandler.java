package dev.interview.concurrency.m12.ex4;

// Exercise 12.4: what a consumer thread does with one item, such as writing a document to a search index. It runs on
// one of the pipeline's consumer threads. An exception fails only this item: the pipeline counts it, hands it to the
// FailureReporter and takes the next item. During shutdownNow the consumer is interrupted, so a handler that waits
// should let InterruptedException out (or restore the interrupt status).
@FunctionalInterface
public interface ItemHandler<T> {

    void handle(T item) throws Exception;
}
