package dev.interview.concurrency.m13.s01;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

// Asks every source for a quote at the same time and waits at most `timeout` for all of them (M13 §1). The pool
// belongs to the caller: this class submits tasks and reads their futures, it never creates or stops threads.
public final class QuoteFetcher {

    private final ExecutorService pool;
    private final Duration timeout;

    public QuoteFetcher(ExecutorService pool, Duration timeout) {
        this.pool = pool;
        this.timeout = timeout;
    }

    public QuoteReport fetchAll(List<QuoteSource> sources) throws InterruptedException {
        List<Callable<Quote>> calls =
                sources.stream().<Callable<Quote>>map(source -> source::fetch).toList();
        // Timed invokeAll: returns when all are done or the time is up, and cancels the unfinished ones.
        List<Future<Quote>> futures = pool.invokeAll(calls, timeout.toNanos(), TimeUnit.NANOSECONDS);

        List<Quote> quotes = new ArrayList<>();
        Map<String, String> failures = new LinkedHashMap<>();
        List<String> timedOut = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) { // futures come back in the order of the tasks
            String source = sources.get(i).name();
            Future<Quote> future = futures.get(i);
            switch (future.state()) {
                case SUCCESS -> quotes.add(future.resultNow());
                case FAILED -> failures.put(source, String.valueOf(future.exceptionNow()));
                case CANCELLED -> timedOut.add(source);
                case RUNNING -> throw new IllegalStateException("invokeAll returned an unfinished future");
            }
        }
        return new QuoteReport(quotes, failures, timedOut);
    }
}
