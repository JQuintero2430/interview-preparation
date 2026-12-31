package dev.interview.concurrency.m13.s11;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import dev.interview.concurrency.m13.support.Pools.BlockingTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SnapshotExecutorTest {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private final ThreadLocal<String> requestId = new ThreadLocal<>();
    private final ThreadLocal<String> tenant = new ThreadLocal<>();
    private final List<ContextSlot<?>> slots = List.of(new ThreadLocalSlot<>(requestId), new ThreadLocalSlot<>(tenant));

    @AfterEach
    void clearCaller() {
        requestId.remove();
        tenant.remove();
    }

    @Test
    @DisplayName("M13 §11 · the snapshot is taken at submission: a queued task sees the caller's value of that moment")
    void capturesAtSubmission() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        SnapshotExecutor executor = new SnapshotExecutor(pool, slots);
        BlockingTask blocker = new BlockingTask();
        try {
            pool.execute(blocker);
            blocker.awaitStarted();
            requestId.set("req-1");

            CompletableFuture<String> seen = CompletableFuture.supplyAsync(requestId::get, executor);
            requestId.set("req-2");
            blocker.release();

            assertThat(seen.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo("req-1");
        } finally {
            blocker.release();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }

    @Test
    @DisplayName("M13 §11 · a capturing executor restores every slot in the task and leaves the worker clean after it")
    void restoresThenLeavesTheWorkerClean() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        SnapshotExecutor executor = new SnapshotExecutor(pool, slots);
        try {
            requestId.set("req-1");
            tenant.set("acme");

            String inTask = CompletableFuture.supplyAsync(() -> requestId.get() + "/" + tenant.get(), executor)
                    .get(BOUND.toSeconds(), TimeUnit.SECONDS);
            String afterOnSameThread =
                    pool.submit(() -> requestId.get() + "/" + tenant.get()).get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(inTask).isEqualTo("req-1/acme");
            assertThat(afterOnSameThread).isEqualTo("null/null");
        } finally {
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }

    @Test
    @DisplayName("M13 §11 · under CallerRunsPolicy the snapshot puts the caller's own value back after the task")
    void callerRunsKeepsTheCallersContext() throws Exception {
        ThreadPoolExecutor pool = callerRunsPoolWithOneBusyWorker();
        try {
            requestId.set("req-7");
            AtomicReference<String> ranOn = new AtomicReference<>();

            new SnapshotExecutor(pool, slots)
                    .execute(() -> ranOn.set(Thread.currentThread().getName() + ":" + requestId.get()));

            assertThat(ranOn).hasValue(Thread.currentThread().getName() + ":req-7");
            assertThat(requestId.get()).isEqualTo("req-7");
        } finally {
            releaseAndShutdown(pool);
        }
    }

    @Test
    @DisplayName("M13 §11 · a wrapper that removes in finally wipes the caller's own value when CallerRunsPolicy"
            + " runs the task on the caller")
    void clearingWrapperWipesTheCallerUnderCallerRuns() throws Exception {
        ThreadPoolExecutor pool = callerRunsPoolWithOneBusyWorker();
        try {
            requestId.set("req-7");
            AtomicReference<String> seen = new AtomicReference<>();

            new ClearingExecutor(pool, requestId).execute(() -> seen.set(requestId.get()));

            assertThat(seen).hasValue("req-7");
            assertThat(requestId.get()).isNull();
        } finally {
            releaseAndShutdown(pool);
        }
    }

    @Test
    @DisplayName("M13 §11 · a captured mutable object is shared, not copied: the task and the caller hold the same"
            + " instance")
    void mutableContextIsShared() throws Exception {
        ThreadLocal<List<String>> breadcrumbs = new ThreadLocal<>();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        SnapshotExecutor executor = new SnapshotExecutor(pool, List.of(new ThreadLocalSlot<>(breadcrumbs)));
        try {
            List<String> callerList = new ArrayList<>(List.of("controller"));
            breadcrumbs.set(callerList);

            List<String> taskList = CompletableFuture.supplyAsync(
                            () -> {
                                breadcrumbs.get().add("async-step");
                                return breadcrumbs.get();
                            },
                            executor)
                    .get(BOUND.toSeconds(), TimeUnit.SECONDS);

            assertThat(taskList).isSameAs(callerList);
            assertThat(callerList).containsExactly("controller", "async-step");
        } finally {
            breadcrumbs.remove();
            Pools.shutdownAndAwait(pool, BOUND);
        }
    }

    private ThreadPoolExecutor callerRunsPoolWithOneBusyWorker() throws InterruptedException {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(), new ThreadPoolExecutor.CallerRunsPolicy());
        BlockingTask blocker = new BlockingTask();
        pool.execute(blocker);
        blocker.awaitStarted();
        busy.set(blocker);
        return pool;
    }

    private final AtomicReference<BlockingTask> busy = new AtomicReference<>();

    private void releaseAndShutdown(ThreadPoolExecutor pool) throws InterruptedException {
        busy.get().release();
        Pools.shutdownAndAwait(pool, BOUND);
    }
}
