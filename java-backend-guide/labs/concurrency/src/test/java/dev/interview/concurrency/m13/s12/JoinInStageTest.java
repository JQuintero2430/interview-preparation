package dev.interview.concurrency.m13.s12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class JoinInStageTest {

    @RepeatedTest(20)
    @DisplayName(
            "M13 §12 · join inside a CompletableFuture stage on a one-thread executor starves the stage it waits for")
    void joinInsideAStageStarves() throws Exception {
        ThreadPoolExecutor checkout = ThreadStarvationTest.fixedPool("checkout", 1);
        CompletableFuture<CompletableFuture<String>> innerStage = new CompletableFuture<>();
        try {
            CompletableFuture<String> order = CompletableFuture.supplyAsync(
                            () -> {
                                CompletableFuture<String> price =
                                        CompletableFuture.supplyAsync(() -> "price", checkout);
                                innerStage.complete(price);
                                return "cart+" + price.join(); // the only thread waits for a task queued behind it
                            },
                            checkout)
                    .orTimeout(200, TimeUnit.MILLISECONDS);
            CompletableFuture<String> price = innerStage.get(10, TimeUnit.SECONDS);

            assertThatThrownBy(() -> order.get(10, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(TimeoutException.class);
            // The timeout completed the caller's future; the thread is still inside join and the price still queued.
            assertThat(price).isNotDone();
            assertThat(PoolSnapshot.of(checkout)).isEqualTo(new PoolSnapshot(1, 1, 1, 1, 0));
        } finally {
            innerStage.thenAccept(price -> price.complete("released by the test")); // lets join return
            Pools.shutdownAndAwait(checkout);
        }
    }

    @RepeatedTest(20)
    @DisplayName(
            "M13 §12 · thenCompose on the same one-thread executor completes, because no thread waits for the inner stage")
    void thenComposeOnTheSameExecutorCompletes() throws Exception {
        ThreadPoolExecutor checkout = ThreadStarvationTest.fixedPool("checkout", 1);
        try {
            CompletableFuture<String> order = CompletableFuture.supplyAsync(() -> "cart", checkout)
                    .thenCompose(cart -> CompletableFuture.supplyAsync(() -> cart + "+price", checkout));

            assertThat(order.get(10, TimeUnit.SECONDS)).isEqualTo("cart+price");
        } finally {
            Pools.shutdownAndAwait(checkout);
        }
    }
}
