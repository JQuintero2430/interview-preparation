package dev.interview.concurrency.m13.s01;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m13.support.Pools;
import java.lang.Thread.UncaughtExceptionHandler;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadFactoriesTest {

    private static final UncaughtExceptionHandler IGNORE = (thread, error) -> {};

    @Test
    @DisplayName("M13 §1 · a naming ThreadFactory names every worker")
    void namingFactoryNamesEveryWorker() throws Exception {
        ExecutorService modern = Executors.newFixedThreadPool(3, PoolThreads.named("orders", true, IGNORE));
        ExecutorService legacy = Executors.newFixedThreadPool(3, new LegacyNamedThreadFactory("orders", true, IGNORE));
        try {
            assertThat(Pools.threadNames(modern, 3)).containsExactly("orders-1", "orders-2", "orders-3");
            assertThat(Pools.threadNames(legacy, 3)).containsExactly("orders-1", "orders-2", "orders-3");
        } finally {
            Pools.shutdownAndAwait(modern);
            Pools.shutdownAndAwait(legacy);
        }
    }

    @Test
    @DisplayName("M13 §1 · Thread.ofPlatform().name(prefix, 0).factory() numbers threads from 0")
    void builderFactoryNumbersFromStart() {
        ThreadFactory factory = Thread.ofPlatform().name("worker-", 0).factory();

        List<String> names = List.of(
                factory.newThread(() -> {}).getName(),
                factory.newThread(() -> {}).getName(),
                factory.newThread(() -> {}).getName());

        assertThat(names).containsExactly("worker-0", "worker-1", "worker-2");
    }

    @Test
    @DisplayName("M13 §1 · a naming ThreadFactory sets the daemon flag and the handler it was given")
    void namingFactorySetsDaemonAndHandler() {
        for (ThreadFactory factory : List.of(
                PoolThreads.named("jobs", false, IGNORE), new LegacyNamedThreadFactory("jobs", false, IGNORE))) {
            Thread worker = factory.newThread(() -> {});

            assertThat(worker.isDaemon()).isFalse();
            assertThat(worker.getUncaughtExceptionHandler()).isSameAs(IGNORE);
        }
    }
}
