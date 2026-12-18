package dev.interview.concurrency.m11.s07;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WaitNotifyRulesTest {

    private final Object lock = new Object();
    private final Object other = new Object();
    private boolean ready; // guarded by lock

    @Test
    @DisplayName("M11 §7 · wait, notify and notifyAll without owning the monitor throw IllegalMonitorStateException")
    void withoutTheMonitor_throwsIllegalMonitorState() {
        assertThatThrownBy(lock::wait).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(lock::notify).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(lock::notifyAll).isInstanceOf(IllegalMonitorStateException.class);
    }

    @Test
    @DisplayName("M11 §7 · owning a different monitor is not enough: wait on lock inside synchronized (other) throws")
    void otherMonitor_isNotEnough() {
        synchronized (other) {
            assertThatThrownBy(() -> lock.wait(1_000))
                    .isInstanceOf(IllegalMonitorStateException.class)
                    .hasMessage("current thread is not owner");
            assertThatThrownBy(lock::notifyAll).isInstanceOf(IllegalMonitorStateException.class);
        }
    }

    @Test
    @DisplayName("M11 §7 · wait(timeout) rejects a negative timeout")
    void negativeTimeout_isRejected() {
        synchronized (lock) {
            assertThatThrownBy(() -> lock.wait(-1))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("timeout value is negative");
        }
    }

    @Test
    @DisplayName("M11 §7 · wait releases the monitor, every re-entry included, and restores the re-entries on return")
    void wait_releasesEveryReentry_andRestoresThem() throws InterruptedException {
        AtomicBoolean heldInner = new AtomicBoolean();
        AtomicBoolean heldOuter = new AtomicBoolean();
        AtomicBoolean heldAfter = new AtomicBoolean(true);
        Thread waiter = Waiters.start("m11-s07-waiter", () -> {
            synchronized (lock) {
                synchronized (lock) { // entered twice: entry count 2
                    while (!ready) {
                        lock.wait();
                    }
                    heldInner.set(Thread.holdsLock(lock));
                }
                heldOuter.set(Thread.holdsLock(lock)); // one entry left after the inner block
            }
            heldAfter.set(Thread.holdsLock(lock));
        });
        ThreadStates.awaitState(waiter, Thread.State.WAITING);

        synchronized (lock) { // possible only because wait released both entries
            assertThat(Thread.holdsLock(lock)).isTrue();
            ready = true;
            lock.notifyAll();
        }

        Waiters.assertAllFinish(List.of(waiter));
        assertThat(heldInner).isTrue();
        assertThat(heldOuter).isTrue();
        assertThat(heldAfter).isFalse();
    }

    @Test
    @DisplayName("M11 §7 · wait releases only the monitor it is called on: the waiter keeps every other monitor")
    void wait_keepsOtherMonitors() throws InterruptedException {
        CountDownLatch outerHeld = new CountDownLatch(1);
        Thread waiter = Waiters.start("m11-s07-nested", () -> {
            synchronized (other) {
                synchronized (lock) {
                    outerHeld.countDown();
                    while (!ready) {
                        lock.wait();
                    }
                }
            }
        });
        outerHeld.await();
        ThreadStates.awaitState(waiter, Thread.State.WAITING);

        Thread blocked = Waiters.start("m11-s07-other", () -> {
            synchronized (other) {
                // reached only after the waiter has left other's monitor
            }
        });
        ThreadStates.awaitState(blocked, Thread.State.BLOCKED);

        synchronized (lock) {
            ready = true;
            lock.notifyAll();
        }
        Waiters.assertAllFinish(List.of(waiter, blocked));
    }
}
