package dev.interview.concurrency.m12.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §3: a read-mostly table on a ReentrantReadWriteLock, with release-then-write and a downgrade.
class RoutingTableTest {

    @RepeatedTest(20)
    @DisplayName("M12 §3 · eight readers that find the table stale at the same moment cause exactly one load")
    void concurrentFirstReadsLoadOnce() throws InterruptedException {
        AtomicInteger loads = new AtomicInteger();
        RoutingTable table = new RoutingTable(() -> {
            loads.incrementAndGet();
            return Map.of("acme", "eu-1", "globex", "us-2");
        });
        ConcurrentLinkedQueue<String> answers = new ConcurrentLinkedQueue<>();

        Threads.runConcurrently(8, () -> answers.add(table.route("acme")));

        assertThat(loads).hasValue(1); // the re-check under the write lock stops the other seven
        assertThat(answers).hasSize(8).containsOnly("eu-1");
        assertThat(table.readLockCount()).isZero();
        assertThat(table.isWriteLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §3 · invalidate makes the next route call reload the table")
    void invalidateReloads() {
        AtomicInteger loads = new AtomicInteger();
        RoutingTable table = new RoutingTable(() -> Map.of("acme", "eu-" + loads.incrementAndGet()));

        assertThat(table.route("acme")).isEqualTo("eu-1");
        assertThat(table.route("acme")).isEqualTo("eu-1"); // not stale: no load
        table.invalidate();
        assertThat(table.route("acme")).isEqualTo("eu-2");
        assertThat(table.route("unknown")).isNull();
        assertThat(loads).hasValue(2);
    }

    @Test
    @DisplayName("M12 §3 · a failing load propagates, leaves no lock held, and the next call retries")
    void failedLoadLeavesNoLockHeld() {
        AtomicBoolean fail = new AtomicBoolean(true);
        RoutingTable table = new RoutingTable(() -> {
            if (fail.get()) {
                throw new IllegalStateException("config service down");
            }
            return Map.of("acme", "eu-1");
        });

        assertThatThrownBy(() -> table.route("acme")).hasMessage("config service down");
        assertThat(table.readLockCount()).isZero();
        assertThat(table.isWriteLocked()).isFalse();

        fail.set(false);
        assertThat(table.route("acme")).isEqualTo("eu-1"); // still stale, so it loads again
    }
}
