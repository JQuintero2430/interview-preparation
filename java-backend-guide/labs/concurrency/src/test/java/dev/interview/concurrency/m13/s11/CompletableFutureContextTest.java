package dev.interview.concurrency.m13.s11;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class CompletableFutureContextTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ThreadLocal<String> requestId = new ThreadLocal<>();

    @Test
    @DisplayName("M13 §11 · every async stage given the capturing executor sees the request ID; a stage on the"
            + " default pool does not")
    void defaultPoolStageLosesTheContext() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        SnapshotExecutor withContext = new SnapshotExecutor(pool, List.of(new ThreadLocalSlot<>(requestId)));
        try {
            requestId.set("req-9");

            List<String> seen = CompletableFuture.supplyAsync(
                            () -> List.of(String.valueOf(requestId.get())), withContext)
                    .thenApplyAsync(this::appendCurrent, withContext)
                    .thenApplyAsync(this::appendCurrent)
                    .get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(seen).containsExactly("req-9", "req-9", "null");
        } finally {
            requestId.remove();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §11 · the capture runs on the thread that submits the next stage: after one hop on the default"
            + " pool, a later stage on the capturing executor sees no request ID")
    void oneUnwrappedHopBreaksLaterStages() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        SnapshotExecutor withContext = new SnapshotExecutor(pool, List.of(new ThreadLocalSlot<>(requestId)));
        CountDownLatch registered = new CountDownLatch(1);
        try {
            requestId.set("req-9");

            CompletableFuture<List<String>> chain = CompletableFuture.supplyAsync(
                            () -> {
                                awaitQuietly(registered);
                                return List.of(String.valueOf(requestId.get()));
                            },
                            withContext)
                    .thenApplyAsync(this::appendCurrent)
                    .thenApplyAsync(this::appendCurrent, withContext);
            registered.countDown();

            assertThat(chain.get(BOUND.toSeconds(), TimeUnit.SECONDS)).containsExactly("req-9", "null", "null");
        } finally {
            registered.countDown();
            requestId.remove();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }

    private List<String> appendCurrent(List<String> soFar) {
        List<String> next = new ArrayList<>(soFar);
        next.add(String.valueOf(requestId.get()));
        return next;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            if (!latch.await(BOUND.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException("stages not registered within " + BOUND);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
