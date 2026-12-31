package dev.interview.concurrency.m13.s12;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.s05.PoolSizing;
import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SlowDownstreamTest {

    @RepeatedTest(20)
    @DisplayName(
            "M13 §12 · a timeout at the caller does not return the pool thread: the callers fail, the slow calls still hold the pool")
    void callerTimeoutLeavesThePoolSaturated() throws Exception {
        ThreadPoolExecutor api = ThreadStarvationTest.fixedPool("api", 2);
        CountDownLatch partnerAnswers = new CountDownLatch(1); // the partner answers only when the test says so
        try {
            List<BlockingTask> partnerCalls =
                    List.of(new BlockingTask(partnerAnswers), new BlockingTask(partnerAnswers));
            List<CompletableFuture<Void>> callers = partnerCalls.stream()
                    .map(call -> CompletableFuture.runAsync(call, api).orTimeout(100, TimeUnit.MILLISECONDS))
                    .toList();
            for (BlockingTask call : partnerCalls) {
                call.awaitStarted();
            }

            for (CompletableFuture<Void> caller : callers) {
                assertThatThrownBy(() -> caller.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(TimeoutException.class);
            }
            AtomicInteger catalogRuns = new AtomicInteger();
            Future<?> catalog = api.submit(catalogRuns::incrementAndGet);

            assertThat(PoolSnapshot.of(api)).isEqualTo(new PoolSnapshot(2, 2, 2, 1, 0));
            assertThat(PoolSnapshot.of(api).saturated()).isTrue();
            assertThat(catalog.isDone()).isFalse();
            assertThat(partnerCalls).noneMatch(BlockingTask::wasInterrupted);

            partnerAnswers.countDown();
            catalog.get(10, TimeUnit.SECONDS);
            assertThat(catalogRuns).hasValue(1);
        } finally {
            partnerAnswers.countDown();
            Pools.shutdownAndAwait(api);
        }
    }

    @RepeatedTest(20)
    @DisplayName(
            "M13 §12 · a timeout on the call itself returns the thread: the fast task runs while the partner is still silent")
    void callTimeoutReturnsTheThread() throws Exception {
        ThreadPoolExecutor api = ThreadStarvationTest.fixedPool("api", 2);
        CountDownLatch partnerAnswers = new CountDownLatch(1); // never answers during the test
        Callable<String> partnerCall = () -> {
            if (!partnerAnswers.await(100, TimeUnit.MILLISECONDS)) { // the client's own read timeout
                throw new IllegalStateException("partner did not answer within 100 ms");
            }
            return "answer";
        };
        try {
            List<Future<String>> slow = List.of(api.submit(partnerCall), api.submit(partnerCall));
            AtomicInteger catalogRuns = new AtomicInteger();
            Future<?> catalog = api.submit(catalogRuns::incrementAndGet);

            catalog.get(10, TimeUnit.SECONDS);
            assertThat(catalogRuns).hasValue(1);
            assertThat(partnerAnswers.getCount()).isEqualTo(1);
            for (Future<String> call : slow) {
                assertThatThrownBy(() -> call.get(10, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class)
                        .hasCauseInstanceOf(IllegalStateException.class)
                        .hasRootCauseMessage("partner did not answer within 100 ms");
            }
        } finally {
            Pools.shutdownAndAwait(api);
        }
    }

    @Test
    @DisplayName("M13 §12 · Little's Law: 20 calls per second need 2 busy threads at 100 ms each and 200 at 10 s each")
    void threadsHeldGrowWithTheDownstreamLatency() {
        assertThat(PoolSizing.fromLittlesLaw(20, Duration.ofMillis(100))).isEqualTo(2);
        assertThat(PoolSizing.fromLittlesLaw(20, Duration.ofSeconds(10))).isEqualTo(200);
    }

    @Test
    @DisplayName("M13 §12 · an idle pool is not saturated: free threads and an empty queue")
    void idlePoolIsNotSaturated() throws InterruptedException {
        ThreadPoolExecutor api = ThreadStarvationTest.fixedPool("api", 2);
        try {
            assertThat(PoolSnapshot.of(api)).isEqualTo(new PoolSnapshot(0, 0, 2, 0, 0));
            assertThat(PoolSnapshot.of(api).saturated()).isFalse();
        } finally {
            Pools.shutdownAndAwait(api);
        }
    }
}
