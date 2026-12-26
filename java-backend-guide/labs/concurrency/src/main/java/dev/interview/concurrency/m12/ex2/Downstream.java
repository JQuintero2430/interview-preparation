package dev.interview.concurrency.m12.ex2;

// Exercise 12.2: the slow call that LimitedClient protects, such as an HTTP request to a partner API that allows only
// a few concurrent calls per client. Any exception it throws is the downstream's failure, not the limiter's.
@FunctionalInterface
public interface Downstream<T> {

    T send(String request) throws Exception;
}
