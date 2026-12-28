package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QuoteFetcherTest {

    @Test
    @DisplayName("M13 §1 · QuoteFetcher returns the quotes in source order and reports failed sources")
    void quotesInOrderAndFailuresReported() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            QuoteFetcher fetcher = new QuoteFetcher(pool, Duration.ofSeconds(5));

            QuoteReport report = fetcher.fetchAll(List.of(
                    source("acme", () -> new Quote("acme", 120)),
                    source("broken", () -> {
                        throw new IOException("supplier down");
                    }),
                    source("cheapo", () -> new Quote("cheapo", 99))));

            assertThat(report.quotes()).containsExactly(new Quote("acme", 120), new Quote("cheapo", 99));
            assertThat(report.failures()).isEqualTo(Map.of("broken", "java.io.IOException: supplier down"));
            assertThat(report.timedOut()).isEmpty();
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §1 · QuoteFetcher cancels and reports a source that does not answer in time, within a bound")
    void slowSourceIsCancelled() throws InterruptedException {
        BlockingTask neverAnswers = new BlockingTask();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            QuoteFetcher fetcher = new QuoteFetcher(pool, Duration.ofMillis(200));
            long start = System.nanoTime();

            QuoteReport report =
                    fetcher.fetchAll(List.of(source("acme", () -> new Quote("acme", 120)), source("slow", () -> {
                        neverAnswers.call();
                        return new Quote("slow", 1);
                    })));

            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(report.quotes()).containsExactly(new Quote("acme", 120));
            assertThat(report.timedOut()).containsExactly("slow");
            if (neverAnswers.hasStarted()) { // a task cancelled before it started never runs at all
                neverAnswers.awaitInterrupted();
            }
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static QuoteSource source(String name, Fetch fetch) {
        return new QuoteSource() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public Quote fetch() throws Exception {
                return fetch.get();
            }
        };
    }

    @FunctionalInterface
    private interface Fetch {
        Quote get() throws Exception;
    }
}
