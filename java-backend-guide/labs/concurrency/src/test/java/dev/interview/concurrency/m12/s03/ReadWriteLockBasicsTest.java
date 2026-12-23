package dev.interview.concurrency.m12.s03;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M12 §3: the ReentrantReadWriteLock contract: shared reads, exclusive writes, downgrade yes, upgrade no.
class ReadWriteLockBasicsTest {

    @Test
    @DisplayName("M12 §3 · two readers hold the read lock at the same time")
    void twoReadersAtOnce() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        CountDownLatch release = new CountDownLatch(1);
        Thread reader = holdInAnotherThread("reader", rwl.readLock(), release);
        try {
            assertThat(rwl.readLock().tryLock()).isTrue(); // a second reader gets in at once
            try {
                assertThat(rwl.getReadLockCount()).isEqualTo(2);
                assertThat(rwl.getReadHoldCount()).isEqualTo(1); // this thread's own holds
            } finally {
                rwl.readLock().unlock();
            }
        } finally {
            release.countDown();
            Threads.joinAll(Threads.DEFAULT_BOUND, reader);
        }
    }

    @Test
    @DisplayName("M12 §3 · a writer waits while a reader holds the read lock")
    void writerWaitsForReader() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        CountDownLatch release = new CountDownLatch(1);
        Thread reader = holdInAnotherThread("reader", rwl.readLock(), release);
        AtomicBoolean wrote = new AtomicBoolean();
        Thread writer = Threads.startDaemon("writer", () -> {
            rwl.writeLock().lock();
            try {
                wrote.set(true);
            } finally {
                rwl.writeLock().unlock();
            }
        });
        try {
            ThreadStates.awaitState(writer, Thread.State.WAITING); // parked, like every AQS waiter
            assertThat(rwl.hasQueuedThread(writer)).isTrue();
            assertThat(wrote).isFalse();
        } finally {
            release.countDown(); // the last reader leaves: the writer gets the lock
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, reader, writer);
        assertThat(wrote).isTrue();
    }

    @Test
    @DisplayName(
            "M12 §3 · a reader cannot upgrade: tryLock on the write lock fails while the thread holds the read lock")
    void readerCannotUpgrade() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        rwl.readLock().lock();
        try {
            assertThat(rwl.writeLock().tryLock()).isFalse(); // no other thread holds anything
            long start = System.nanoTime();
            assertThat(rwl.writeLock().tryLock(100, TimeUnit.MILLISECONDS)).isFalse(); // waiting does not help
            assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(5));
            assertThat(rwl.isWriteLocked()).isFalse();
            assertThat(rwl.getReadHoldCount()).isEqualTo(1);
        } finally {
            rwl.readLock().unlock();
        }
        assertThat(rwl.writeLock().tryLock()).isTrue(); // once the read hold is gone, the same call succeeds
        rwl.writeLock().unlock();
    }

    @Test
    @DisplayName(
            "M12 §3 · a reader that asks for the write lock waits with nobody to wake it; only an interrupt ends it")
    void upgradeAttemptWaitsUntilInterrupted() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        AtomicReference<Throwable> outcome = new AtomicReference<>();
        Thread upgrader = Threads.startDaemon("upgrader", () -> {
            rwl.readLock().lock();
            try {
                rwl.writeLock().lockInterruptibly(); // waits for every reader to leave, itself included
                outcome.set(new AssertionError("got the write lock while holding the read lock"));
            } catch (InterruptedException e) {
                outcome.set(e);
            } finally {
                rwl.readLock().unlock();
            }
        });
        ThreadStates.awaitState(upgrader, Thread.State.WAITING);
        assertThat(rwl.hasQueuedThread(upgrader)).isTrue();
        assertThat(rwl.getReadLockCount()).isEqualTo(1); // its own read hold is what it waits for
        long[] deadlocked = ManagementFactory.getThreadMXBean().findDeadlockedThreads();
        assertThat(deadlocked == null ? new long[0] : deadlocked)
                .doesNotContain(upgrader.threadId()); // a read hold has no owner, so there is no cycle to find

        upgrader.interrupt();
        Threads.joinAll(Threads.DEFAULT_BOUND, upgrader);

        assertThat(outcome.get()).isInstanceOf(InterruptedException.class);
        assertThat(rwl.getReadLockCount()).isZero();
    }

    @Test
    @DisplayName("M12 §3 · a writer can downgrade to a read lock")
    void writerCanDowngrade() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        rwl.writeLock().lock();
        rwl.readLock().lock(); // a writer may take the read lock
        rwl.writeLock().unlock(); // downgraded: still a reader

        try {
            assertThat(rwl.isWriteLocked()).isFalse();
            assertThat(rwl.getReadHoldCount()).isEqualTo(1);
            assertThat(tryInAnotherThread(rwl.readLock())).isTrue(); // other readers may now share
            assertThat(tryInAnotherThread(rwl.writeLock())).isFalse(); // but no writer can change the data
        } finally {
            rwl.readLock().unlock();
        }
    }

    @Test
    @DisplayName("M12 §3 · both locks are reentrant and count holds per thread")
    void holdCounts() {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        rwl.readLock().lock();
        rwl.readLock().lock();
        assertThat(rwl.getReadHoldCount()).isEqualTo(2);
        assertThat(rwl.getReadLockCount()).isEqualTo(2);
        rwl.readLock().unlock();
        rwl.readLock().unlock();

        rwl.writeLock().lock();
        rwl.writeLock().lock();
        assertThat(rwl.getWriteHoldCount()).isEqualTo(2);
        assertThat(rwl.isWriteLockedByCurrentThread()).isTrue();
        rwl.writeLock().unlock();
        rwl.writeLock().unlock();
        assertThat(rwl.isWriteLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §3 · only the write lock has conditions; readLock().newCondition() throws")
    void onlyTheWriteLockHasConditions() {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();

        assertThat(rwl.writeLock().newCondition()).isNotNull();
        assertThatThrownBy(() -> rwl.readLock().newCondition()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("M12 §3 · unlocking a read lock this thread does not hold throws IllegalMonitorStateException")
    void unlockWithoutHoldThrows() {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();

        assertThatThrownBy(() -> rwl.readLock().unlock()).isInstanceOf(IllegalMonitorStateException.class);
        assertThatThrownBy(() -> rwl.writeLock().unlock()).isInstanceOf(IllegalMonitorStateException.class);
    }

    @Test
    @DisplayName("M12 §3 · non-fair mode: a new reader queues behind a waiting writer, but readLock().tryLock() barges")
    void newReaderQueuesBehindWaitingWriter() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock(); // non-fair, the default
        CountDownLatch release = new CountDownLatch(1);
        Thread firstReader = holdInAnotherThread("first-reader", rwl.readLock(), release);
        Thread writer = Threads.startDaemon("writer", () -> lockAndUnlock(rwl.writeLock()));
        ThreadStates.awaitState(writer, Thread.State.WAITING);
        Thread lateReader = Threads.startDaemon("late-reader", () -> lockAndUnlock(rwl.readLock()));
        try {
            // Only a reader holds the lock, yet the late reader parks: the head of the queue is a writer.
            ThreadStates.awaitState(lateReader, Thread.State.WAITING);
            assertThat(rwl.hasQueuedThread(lateReader)).isTrue();
            assertThat(rwl.getReadLockCount()).isEqualTo(1);

            assertThat(rwl.readLock().tryLock()).isTrue(); // untimed tryLock ignores the queue
            rwl.readLock().unlock();
        } finally {
            release.countDown();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, firstReader, writer, lateReader);
        assertThat(rwl.getReadLockCount()).isZero();
        assertThat(rwl.isWriteLocked()).isFalse();
    }

    @Test
    @DisplayName("M12 §3 · ThreadMXBean lists the write lock under its owner's locked synchronizers, never a read hold")
    void onlyTheWriterIsAnOwner() throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();
        CountDownLatch release = new CountDownLatch(1);
        Thread reader = holdInAnotherThread("reader", rwl.readLock(), release);
        try {
            assertThat(lockedSynchronizers(reader)).isEmpty();
        } finally {
            release.countDown();
            Threads.joinAll(Threads.DEFAULT_BOUND, reader);
        }

        CountDownLatch releaseWriter = new CountDownLatch(1);
        Thread writer = holdInAnotherThread("writer", rwl.writeLock(), releaseWriter);
        try {
            assertThat(lockedSynchronizers(writer))
                    .containsExactly("java.util.concurrent.locks.ReentrantReadWriteLock$NonfairSync");
        } finally {
            releaseWriter.countDown();
            Threads.joinAll(Threads.DEFAULT_BOUND, writer);
        }
    }

    private static String[] lockedSynchronizers(Thread thread) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        ThreadInfo info = threads.getThreadInfo(new long[] {thread.threadId()}, false, true)[0];
        return Arrays.stream(info.getLockedSynchronizers())
                .map(lock -> lock.getClassName())
                .toArray(String[]::new);
    }

    // Starts a thread that takes the lock, holds it until release opens, then unlocks; returns once it holds it.
    private static Thread holdInAnotherThread(String name, Lock lock, CountDownLatch release)
            throws InterruptedException {
        CountDownLatch holding = new CountDownLatch(1);
        Thread holder = Threads.startDaemon(name, () -> {
            lock.lock();
            try {
                holding.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                lock.unlock();
            }
        });
        assertThat(holding.await(5, TimeUnit.SECONDS)).isTrue();
        return holder;
    }

    private static boolean tryInAnotherThread(Lock lock) throws InterruptedException {
        AtomicBoolean acquired = new AtomicBoolean();
        Thread trier = Threads.startDaemon("trier", () -> {
            if (lock.tryLock()) {
                acquired.set(true);
                lock.unlock();
            }
        });
        Threads.joinAll(Duration.ofSeconds(5), trier);
        return acquired.get();
    }

    private static void lockAndUnlock(Lock lock) {
        lock.lock();
        lock.unlock();
    }
}
