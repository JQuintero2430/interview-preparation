package dev.interview.concurrency.m12.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// Claims of the M12 question bank (Q12.01 to Q12.30). Output questions run their Q12_mm main in a child JVM, so the
// thread names and the interrupt status are those of a real program, not of the test runner.
class Q12OutputsTest {

    @Test
    @DisplayName("Q12.02 · the owner's tryLock re-enters (hold count 2), another thread's fails; a third unlock throws")
    void q12_02() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_02.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "owner tryLock(): true",
                        "owner hold count: 2",
                        "other tryLock(): false",
                        "other hold count: 0",
                        "after one unlock(): locked=true, hold count 1",
                        "after two unlock(): locked=false, hold count 0",
                        "third unlock(): java.lang.IllegalMonitorStateException");
    }

    @Test
    @DisplayName("Q12.03 · the early return leaves the lock held: other threads cannot take it")
    void q12_03_earlyReturnLeavesTheLockHeld() throws InterruptedException {
        Q12_03.SeatReservations seats = new Q12_03.SeatReservations(2);

        assertThat(seats.reserve(5)).isFalse();

        assertThat(seats.lock().isLocked()).isTrue();
        assertThat(seats.lock().getHoldCount()).isEqualTo(1);
        assertThat(tryLockFromAnotherThread(seats.lock())).isFalse();
        seats.lock().unlock(); // clean up the leaked hold
    }

    @Test
    @DisplayName("Q12.03 · fixed: the early return inside try releases the lock")
    void q12_03_fixedEarlyReturnReleasesTheLock() throws InterruptedException {
        Q12_03.FixedSeatReservations seats = new Q12_03.FixedSeatReservations(2);

        assertThat(seats.reserve(5)).isFalse();
        assertThat(seats.reserve(2)).isTrue();

        assertThat(seats.lock().isLocked()).isFalse();
        assertThat(tryLockFromAnotherThread(seats.lock())).isTrue();
    }

    @Test
    @DisplayName("Q12.03 · lockInterruptibly inside try: the unlock in finally replaces InterruptedException")
    void q12_03_acquireInsideTryHidesTheCause() {
        Q12_03.AuditTrail trail = new Q12_03.AuditTrail();

        Thread.currentThread().interrupt();
        assertThatThrownBy(() -> trail.append("refund 42"))
                .isExactlyInstanceOf(IllegalMonitorStateException.class)
                .hasNoCause();

        assertThat(Thread.interrupted()).isFalse(); // the cancellation is lost as well
        assertThat(trail.size()).isZero();
    }

    @Test
    @DisplayName("Q12.03 · fixed: the acquire before try lets InterruptedException reach the caller")
    void q12_03_fixedAcquireBeforeTry() throws InterruptedException {
        Q12_03.FixedAuditTrail trail = new Q12_03.FixedAuditTrail();

        Thread.currentThread().interrupt();
        assertThatThrownBy(() -> trail.append("refund 42")).isExactlyInstanceOf(InterruptedException.class);

        assertThat(Thread.interrupted()).isFalse(); // cleared by the throw: the caller must restore it
        trail.append("refund 43");
        assertThat(trail.size()).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "Q12.03 · unlock on the pool thread throws IllegalMonitorStateException; the caller still owns the lock")
    void q12_03_unlockFromAnotherThread() throws InterruptedException {
        Q12_03.ExportJob job = new Q12_03.ExportJob();
        CountDownLatch workMayFinish = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<Void> export = job.start(() -> await(workMayFinish), pool);
            workMayFinish.countDown(); // the work completes on the pool thread, which then runs the unlock

            assertThatThrownBy(export::join)
                    .isInstanceOf(CompletionException.class)
                    .hasCauseExactlyInstanceOf(IllegalMonitorStateException.class);
            assertThat(job.lock().isHeldByCurrentThread()).isTrue();
            assertThat(tryLockFromAnotherThread(job.lock())).isFalse();
            job.lock().unlock();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("Q12.03 · fixed: a semaphore permit released on the pool thread allows the next export")
    void q12_03_fixedPermitReleasedByThePool() throws InterruptedException {
        Q12_03.FixedExportJob job = new Q12_03.FixedExportJob();
        CountDownLatch workMayFinish = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            CompletableFuture<Void> first = job.start(() -> await(workMayFinish), pool);
            assertThatThrownBy(job.start(() -> {}, pool)::join).hasCauseExactlyInstanceOf(IllegalStateException.class);

            workMayFinish.countDown();
            first.join();
            assertThat(job.start(() -> {}, pool).get(5, TimeUnit.SECONDS)).isNull();
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName(
            "Q12.07 · unpark before park is kept, two unparks give one permit, park on an interrupted thread returns")
    void q12_07() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_07.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "unpark, then parkNanos(1 min) returns at once: true",
                        "two unparks, then two parks: first returned=true, worker is now WAITING",
                        "interrupted, then parkNanos(1 min) returns at once: true",
                        "interrupt status after park: true",
                        "parkNanos(1 min) again returns at once: true",
                        "Thread.interrupted(): true, then false");
    }

    private static boolean tryLockFromAnotherThread(ReentrantLock lock) throws InterruptedException {
        AtomicBoolean acquired = new AtomicBoolean();
        Thread other = Threads.startDaemon("other", () -> {
            if (lock.tryLock()) {
                acquired.set(true);
                lock.unlock();
            }
        });
        Threads.joinAll(Threads.DEFAULT_BOUND, other);
        return acquired.get();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never released the work");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
