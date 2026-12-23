package dev.interview.concurrency.m12.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.StampedLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §3: StampedLock's stamps, its optimistic read and what it does not do (reentrancy, ownership, conditions).
class StampedLockBasicsTest {

    @Test
    @DisplayName("M12 §3 · validate fails after an intervening write and succeeds otherwise")
    void validateDetectsAnInterveningWrite() {
        StampedLock lock = new StampedLock();
        long optimistic = lock.tryOptimisticRead();
        assertThat(optimistic).isNotZero();
        assertThat(lock.validate(optimistic)).isTrue(); // nothing happened since the stamp

        long readStamp = lock.readLock(); // readers do not invalidate optimistic stamps
        lock.unlockRead(readStamp);
        assertThat(lock.validate(optimistic)).isTrue();

        long writeStamp = lock.writeLock();
        assertThat(lock.validate(optimistic)).isFalse(); // a writer holds the lock
        assertThat(lock.tryOptimisticRead()).isZero(); // and no optimistic read can start
        lock.unlockWrite(writeStamp);

        assertThat(lock.validate(optimistic)).isFalse(); // the write happened: the old stamp stays invalid
        assertThat(lock.validate(lock.tryOptimisticRead())).isTrue(); // a new stamp is valid again
        assertThat(lock.validate(0L)).isFalse(); // the failure value never validates
    }

    @Test
    @DisplayName("M12 §3 · StampedLock is not reentrant: a second writeLock attempt from the owner does not succeed")
    void notReentrant() {
        StampedLock lock = new StampedLock();
        long stamp = lock.writeLock();
        try {
            assertThat(lock.tryWriteLock()).isZero(); // the owner is refused like anyone else
            assertThat(lock.tryReadLock()).isZero();
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    @Test
    @DisplayName("M12 §3 · a thread that re-enters writeLock waits for itself; only an interrupt ends it")
    void reenteringWaitsForItself() throws InterruptedException {
        StampedLock lock = new StampedLock();
        AtomicReference<Throwable> outcome = new AtomicReference<>();
        Thread owner = Threads.startDaemon("owner", () -> {
            long stamp = lock.writeLock();
            try {
                lock.writeLockInterruptibly(); // e.g. a callback that calls another locked method
                outcome.set(new AssertionError("re-entered a StampedLock"));
            } catch (InterruptedException e) {
                outcome.set(e);
            } finally {
                lock.unlockWrite(stamp);
            }
        });
        ThreadStates.awaitState(owner, Thread.State.WAITING);
        assertThat(lock.isWriteLocked()).isTrue();

        owner.interrupt();
        Threads.joinAll(Threads.DEFAULT_BOUND, owner);

        assertThat(outcome.get()).isInstanceOf(InterruptedException.class);
        assertThat(lock.isWriteLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §3 · a StampedLock has no owner: another thread may release the write stamp")
    void noOwnership() throws InterruptedException {
        StampedLock lock = new StampedLock();
        long stamp = lock.writeLock();

        Thread other = Threads.startDaemon("other", () -> lock.unlockWrite(stamp));
        Threads.joinAll(Threads.DEFAULT_BOUND, other);

        assertThat(lock.isWriteLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §3 · unlocking with a stamp that does not match the state throws IllegalMonitorStateException")
    void wrongStampThrows() {
        StampedLock lock = new StampedLock();
        long first = lock.writeLock();
        lock.unlockWrite(first);

        assertThatThrownBy(() -> lock.unlockWrite(first)).isInstanceOf(IllegalMonitorStateException.class);
        long read = lock.readLock();
        assertThatThrownBy(() -> lock.unlockWrite(read)).isInstanceOf(IllegalMonitorStateException.class);
        lock.unlockRead(read);
    }

    @Test
    @DisplayName(
            "M12 §3 · tryConvertToWriteLock upgrades a sole reader or a valid optimistic stamp, never with two readers")
    void conversions() {
        StampedLock lock = new StampedLock();
        long read = lock.readLock();
        long write = lock.tryConvertToWriteLock(read); // the only reader: upgraded in one step
        assertThat(StampedLock.isWriteLockStamp(write)).isTrue();
        lock.unlockWrite(write);

        long first = lock.readLock();
        long second = lock.readLock();
        assertThat(lock.tryConvertToWriteLock(first)).isZero(); // another read hold exists
        lock.unlockRead(second);
        lock.unlockRead(first);

        long optimistic = lock.tryOptimisticRead();
        long fromOptimistic = lock.tryConvertToWriteLock(optimistic); // free and still valid
        assertThat(StampedLock.isWriteLockStamp(fromOptimistic)).isTrue();
        assertThat(lock.validate(optimistic)).isFalse(); // the conversion itself is a write
        lock.unlockWrite(fromOptimistic);
    }

    @Test
    @DisplayName("M12 §3 · StampedLock is not a Lock; its Lock views have no conditions")
    void viewsHaveNoConditions() {
        StampedLock lock = new StampedLock();

        assertThat(lock).isNotInstanceOf(java.util.concurrent.locks.Lock.class);
        assertThatThrownBy(() -> lock.asReadLock().newCondition()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> lock.asWriteLock().newCondition()).isInstanceOf(UnsupportedOperationException.class);
    }
}
