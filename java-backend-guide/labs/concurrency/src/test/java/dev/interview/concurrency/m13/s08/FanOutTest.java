package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor.AbortPolicy;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Concurrency proven with a latch instead of a clock (M13 §8). Each fake call counts the latch down and then waits
// for it to reach zero: a call can return true only if every other call was in flight at the same time.
class FanOutTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    private static Supplier<Boolean> fakeCall(CountDownLatch allInFlight, Duration patience) {
        return () -> {
            allInFlight.countDown();
            try {
                return allInFlight.await(patience.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        };
    }

    @RepeatedTest(20)
    @DisplayName("M13 §8 · three independent calls started before joining run concurrently")
    void startAllThenJoin() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch allInFlight = new CountDownLatch(3);
            List<CompletableFuture<Boolean>> calls = List.of(
                    CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool),
                    CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool),
                    CompletableFuture.supplyAsync(fakeCall(allInFlight, BOUND), pool));

            List<Boolean> sawTheOthers = Futures.allAsList(calls).join();

            assertThat(sawTheOthers).containsExactly(true, true, true);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §8 · joining each call before starting the next runs them one at a time, even on a pool of three")
    void joinEachInTurn() throws InterruptedException {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch allInFlight = new CountDownLatch(2);
            Duration patience = Duration.ofMillis(200);

            boolean first = CompletableFuture.supplyAsync(fakeCall(allInFlight, patience), pool)
                    .join();
            boolean second = CompletableFuture.supplyAsync(fakeCall(allInFlight, patience), pool)
                    .join();

            assertThat(first).isFalse(); // it gave up waiting: the second call had not started
            assertThat(second).isTrue(); // the latch was already at zero when it counted down
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §8 · supplyAsync on a full bounded executor throws RejectedExecutionException to the caller")
    void rejectionSurfacesAtSupplyAsync() throws InterruptedException {
        ThreadPoolExecutor pool =
                new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(), new AbortPolicy());
        BlockingTask busy = new BlockingTask();
        try {
            CompletableFuture<Void> first = CompletableFuture.runAsync(busy, pool);
            busy.awaitStarted();

            assertThatThrownBy(() -> CompletableFuture.supplyAsync(() -> "second", pool))
                    .isInstanceOf(RejectedExecutionException.class);

            busy.release();
            assertThat(first.get(BOUND.toNanos(), TimeUnit.NANOSECONDS)).isNull();
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError(e);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }
}
