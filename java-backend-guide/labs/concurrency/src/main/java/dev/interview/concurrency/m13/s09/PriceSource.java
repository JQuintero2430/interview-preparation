package dev.interview.concurrency.m13.s09;

import java.io.IOException;
import java.time.Duration;

// A blocking pricing client (M13 §9). A well-behaved implementation gives up after `timeout` and throws
// java.net.http.HttpTimeoutException, the way HttpClient does when a request timeout is set.
@FunctionalInterface
public interface PriceSource {

    long cents(String sku, Duration timeout) throws IOException, InterruptedException;
}
