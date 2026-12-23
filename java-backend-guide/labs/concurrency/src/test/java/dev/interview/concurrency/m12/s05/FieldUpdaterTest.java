package dev.interview.concurrency.m12.s05;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M12 §5: field updaters check the field when they are created, and Lease uses one for a release-exactly-once flag.
class FieldUpdaterTest {

    static final class Holder {
        int plain;
        volatile long wide;
        volatile int ready;
    }

    @Test
    @DisplayName("M12 §5 · a field updater refuses a non-volatile field")
    void refusesANonVolatileField() {
        assertThatThrownBy(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "plain"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Must be volatile type");
    }

    @Test
    @DisplayName("M12 §5 · an int field updater refuses a field of another type")
    void refusesAFieldOfTheWrongType() {
        assertThatThrownBy(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "wide"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Must be integer type");
    }

    @Test
    @DisplayName("M12 §5 · a field updater for a missing field fails with a wrapped NoSuchFieldException")
    void refusesAMissingField() {
        assertThatThrownBy(() -> AtomicIntegerFieldUpdater.newUpdater(Holder.class, "missing"))
                .isExactlyInstanceOf(RuntimeException.class)
                .hasCauseInstanceOf(NoSuchFieldException.class);
    }

    @Test
    @DisplayName("M12 §5 · a field updater compares and sets a volatile int field in place")
    void updatesTheFieldInPlace() {
        AtomicIntegerFieldUpdater<Holder> ready = AtomicIntegerFieldUpdater.newUpdater(Holder.class, "ready");
        Holder holder = new Holder();

        assertThat(ready.compareAndSet(holder, 0, 1)).isTrue();
        assertThat(ready.compareAndSet(holder, 0, 1)).isFalse();
        assertThat(holder.ready).isEqualTo(1);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §5 · a lease released by 8 threads at once runs its release action exactly once")
    void leaseReleasesExactlyOnce() throws InterruptedException {
        AtomicInteger releaseActions = new AtomicInteger();
        AtomicInteger winners = new AtomicInteger();
        Lease lease = new Lease(releaseActions::incrementAndGet);

        Threads.runConcurrently(8, () -> {
            if (lease.release()) {
                winners.incrementAndGet();
            }
        });

        assertThat(winners.get()).isEqualTo(1);
        assertThat(releaseActions.get()).isEqualTo(1);
        assertThat(lease.isReleased()).isTrue();
        assertThat(lease.release()).isFalse();
    }
}
