package dev.interview.concurrency.m13.s12;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m13.s01.PoolThreads;
import dev.interview.concurrency.m13.support.Pools;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ThreadStarvationTest {

    private static final Duration SHORT_DEADLINE = Duration.ofMillis(200);
    private static final Duration LONG_DEADLINE = Duration.ofSeconds(10);

    @RepeatedTest(20)
    @DisplayName(
            "M13 §12 · nested submissions to a saturated fixed pool time out: no cart finishes until a timeout frees a thread")
    void nestedSubmissionsToTheSamePoolStarve() throws InterruptedException {
        List<Future<Long>> carts = burst(2, 2, SHORT_DEADLINE);

        // The first cart to finish can only time out: no thread is free to run any price before that. The thread
        // it frees may then run the other cart's prices before that cart's own deadline (permitted set).
        assertThat(carts).allMatch(cart -> timedOut(cart) || completed(cart));
        assertThat(carts).anyMatch(ThreadStarvationTest::timedOut);
    }

    @RepeatedTest(20)
    @DisplayName("M13 §12 · a separate pool for the inner level fixes it: the same burst completes")
    void aSeparateInnerPoolCompletes() throws Exception {
        ThreadPoolExecutor cartPool = fixedPool("carts", 2);
        ThreadPoolExecutor pricePool = fixedPool("prices", 2);
        try {
            CartTotals totals = new CartTotals(cartPool, pricePool, new GatedCartPricing(2), LONG_DEADLINE);

            List<Future<Long>> carts = List.of(totals.totalBlocking("c1"), totals.totalBlocking("c2"));

            for (Future<Long> cart : carts) {
                assertThat(cart.get(10, TimeUnit.SECONDS)).isEqualTo(GatedCartPricing.TOTAL_PER_CART);
            }
        } finally {
            Pools.shutdownAndAwait(cartPool);
            Pools.shutdownAndAwait(pricePool);
        }
    }

    @ParameterizedTest(name = "pool of {0}")
    @ValueSource(ints = {2, 4, 8})
    @DisplayName("M13 §12 · a bigger pool only moves the threshold: as many carts as threads hang, one fewer completes")
    void aBiggerPoolMovesTheThreshold(int threads) throws Exception {
        ThreadPoolExecutor shared = fixedPool("carts", threads);
        GatedCartPricing pricing = new GatedCartPricing(threads);
        try {
            CartTotals totals = new CartTotals(shared, shared, pricing, LONG_DEADLINE);
            for (int i = 0; i < threads; i++) {
                totals.totalBlocking("c" + i);
            }
            awaitStuck(shared, pricing, threads);

            assertThat(PoolSnapshot.of(shared)).isEqualTo(new PoolSnapshot(threads, threads, threads, 2 * threads, 0));
        } finally {
            shared.shutdownNow(); // interrupts the waiting carts
            assertThat(shared.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(burst(threads, threads - 1, LONG_DEADLINE)).allMatch(ThreadStarvationTest::completed);
    }

    @RepeatedTest(20)
    @DisplayName("M13 §12 · composing without blocking completes 8 carts on one shared 2-thread pool")
    void composedTotalsCompleteOnASharedPool() throws Exception {
        ThreadPoolExecutor shared = fixedPool("carts", 2);
        try {
            CartTotals totals = new CartTotals(shared, shared, new GatedCartPricing(0), LONG_DEADLINE);
            List<CompletableFuture<Long>> carts = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                carts.add(totals.totalComposed("c" + i));
            }

            for (CompletableFuture<Long> cart : carts) {
                assertThat(cart.get(10, TimeUnit.SECONDS)).isEqualTo(GatedCartPricing.TOTAL_PER_CART);
            }
        } finally {
            Pools.shutdownAndAwait(shared);
        }
    }

    @RepeatedTest(20)
    @DisplayName("M13 §12 · a thread per task cannot starve this way: 8 blocking carts complete on virtual threads")
    void aThreadPerTaskExecutorDoesNotStarve() throws Exception {
        try (ExecutorService perTask = Executors.newVirtualThreadPerTaskExecutor()) {
            CartTotals totals = new CartTotals(perTask, perTask, new GatedCartPricing(8), LONG_DEADLINE);
            List<Future<Long>> carts = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                carts.add(totals.totalBlocking("c" + i));
            }

            for (Future<Long> cart : carts) {
                assertThat(cart.get(10, TimeUnit.SECONDS)).isEqualTo(GatedCartPricing.TOTAL_PER_CART);
            }
        }
    }

    @RepeatedTest(5)
    @DisplayName(
            "M13 §12 · a starved pool: every thread waits on a FutureTask, the parts sit in the queue, and no deadlock is found")
    void starvationEvidence() throws InterruptedException {
        ThreadPoolExecutor shared = fixedPool("carts", 2);
        GatedCartPricing pricing = new GatedCartPricing(2);
        try {
            CartTotals totals = new CartTotals(shared, shared, pricing, LONG_DEADLINE);
            totals.totalBlocking("c1");
            totals.totalBlocking("c2");
            List<Thread> workers = awaitStuck(shared, pricing, 2);

            assertThat(PoolSnapshot.of(shared)).isEqualTo(new PoolSnapshot(2, 2, 2, 4, 0));
            assertThat(PoolSnapshot.of(shared).saturated()).isTrue();

            ThreadMXBean threads = ManagementFactory.getThreadMXBean();
            long[] ids = workers.stream().mapToLong(Thread::threadId).toArray();
            long[] deadlocked = threads.findDeadlockedThreads();
            assertThat(deadlocked == null ? new long[0] : deadlocked).doesNotContain(ids);
            Map<String, Long> groups = ThreadsByPool.group(threads.getThreadInfo(ids, Integer.MAX_VALUE));
            assertThat(groups)
                    .containsExactly(
                            Map.entry("carts · TIMED_WAITING · java.util.concurrent.FutureTask.awaitDone", 2L));
        } finally {
            shared.shutdownNow(); // interrupts the two waiting carts; their get() throws InterruptedException
            assertThat(shared.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static List<Future<Long>> burst(int threads, int carts, Duration deadline) throws InterruptedException {
        ThreadPoolExecutor shared = fixedPool("carts", threads);
        try {
            CartTotals totals = new CartTotals(shared, shared, new GatedCartPricing(carts), deadline);
            List<Future<Long>> futures = new ArrayList<>();
            for (int i = 0; i < carts; i++) {
                futures.add(totals.totalBlocking("c" + i));
            }
            for (Future<Long> future : futures) {
                awaitDone(future);
            }
            return futures;
        } finally {
            Pools.shutdownAndAwait(shared);
        }
    }

    private static boolean timedOut(Future<Long> future) {
        return future.state() == Future.State.FAILED && future.exceptionNow() instanceof TimeoutException;
    }

    private static boolean completed(Future<Long> future) {
        return future.state() == Future.State.SUCCESS && future.resultNow() == GatedCartPricing.TOTAL_PER_CART;
    }

    private static void awaitDone(Future<Long> future) {
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException | InterruptedException | TimeoutException e) {
            // the state is checked by the caller; a future still running after 10 s fails there
        }
    }

    // Every cart has submitted its two prices and every cart thread is parked in a timed get(): the pool can no
    // longer make progress on its own.
    private static List<Thread> awaitStuck(ThreadPoolExecutor pool, GatedCartPricing pricing, int carts) {
        awaitQueued(pool, 2 * carts);
        List<Thread> workers = List.copyOf(pricing.cartThreads());
        assertThat(workers).hasSize(carts);
        workers.forEach(worker -> ThreadStates.awaitState(worker, Thread.State.TIMED_WAITING));
        return workers;
    }

    private static void awaitQueued(ThreadPoolExecutor pool, int tasks) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (pool.getQueue().size() < tasks) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("the queue never reached " + tasks + " tasks: " + PoolSnapshot.of(pool));
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
        }
    }

    // Executors.newFixedThreadPool with daemon threads named after the pool: core = max = threads, unbounded queue.
    static ThreadPoolExecutor fixedPool(String name, int threads) {
        return (ThreadPoolExecutor) Executors.newFixedThreadPool(threads, PoolThreads.named(name, true, (t, e) -> {}));
    }
}
