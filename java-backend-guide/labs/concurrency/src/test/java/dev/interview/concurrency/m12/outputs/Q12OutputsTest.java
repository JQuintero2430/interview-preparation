package dev.interview.concurrency.m12.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Claims of the M12 question bank (Q12.01 to Q12.30). Output questions run their Q12_mm main in a child JVM, so the
// thread names and the interrupt status are those of a real program, not of the test runner.
class Q12OutputsTest {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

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

    @Test
    @DisplayName(
            "Q12.09 · a reader never gets the write lock; a write between tryOptimisticRead and validate fails validate")
    void q12_09() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_09.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "reader's writeLock().tryLock(): false",
                        "reader's writeLock().tryLock(100 ms): false",
                        "upgrader is WAITING, read holds 1, queued for the write lock: true",
                        "upgrader ended with InterruptedException, read holds 0",
                        "no reader left, writeLock().tryLock(): true",
                        "optimistic copies (1.0, 1.0), validate after the write: false",
                        "fallback under readLock(): (2.0, 2.0)",
                        "tryOptimisticRead() while a writer holds the lock: 0");
    }

    @Test
    @DisplayName("Q12.11 · a payment and a refund lock in opposite order, deadlock, and ThreadMXBean names the cycle")
    void q12_11_releasedPathsDeadlock() throws InterruptedException {
        Q12_11.Account customer = new Q12_11.Account(1, 10_000);
        Q12_11.Account merchant = new Q12_11.Account(2, 10_000);
        CyclicBarrier bothHoldOne = new CyclicBarrier(2);
        Q12_11.Payments payments = new Q12_11.ReleasedPayments(() -> awaitBarrier(bothHoldOne));
        AtomicReference<Throwable> payEnded = new AtomicReference<>();
        AtomicReference<Throwable> refundEnded = new AtomicReference<>();
        Thread pay = Threads.startDaemon(
                "payment-1-to-2", () -> record(payEnded, () -> payments.pay(customer, merchant, 500)));
        Thread refund = Threads.startDaemon(
                "refund-2-to-1", () -> record(refundEnded, () -> payments.refund(merchant, customer, 500)));
        try {
            assertThat(awaitCycle()).containsExactlyInAnyOrder(pay.threadId(), refund.threadId());
            ThreadInfo payInfo = THREADS.getThreadInfo(new long[] {pay.threadId()}, false, true)[0];
            ThreadInfo refundInfo = THREADS.getThreadInfo(new long[] {refund.threadId()}, false, true)[0];
            for (ThreadInfo info : List.of(payInfo, refundInfo)) {
                assertThat(info.getThreadState()).isEqualTo(Thread.State.WAITING);
                assertThat(info.getLockInfo().getClassName())
                        .isEqualTo("java.util.concurrent.locks.ReentrantLock$NonfairSync");
                assertThat(info.getLockedSynchronizers()).hasSize(1); // the first lock, held while waiting
            }
            assertThat(payInfo.getLockOwnerName()).isEqualTo("refund-2-to-1");
            assertThat(refundInfo.getLockOwnerName()).isEqualTo("payment-1-to-2");
        } finally {
            pay.interrupt(); // lockInterruptibly is the way out; lock() would wait until a restart
            refund.interrupt();
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, pay, refund);
        assertThat(payEnded.get()).isInstanceOf(InterruptedException.class);
        assertThat(refundEnded.get()).isInstanceOf(InterruptedException.class);
        assertThat(customer.lock().isLocked()).isFalse();
        assertThat(merchant.lock().isLocked()).isFalse();
        assertThat(customer.balanceCents()).isEqualTo(10_000); // nothing moved
        assertThat(merchant.balanceCents()).isEqualTo(10_000);
        assertThat(THREADS.findDeadlockedThreads()).isNull();
    }

    @RepeatedTest(20)
    @DisplayName("Q12.11 · fixed: payments and refunds in both directions finish within the bound and conserve money")
    void q12_11_orderedPathsFinish() throws InterruptedException {
        Q12_11.Account customer = new Q12_11.Account(1, 10_000);
        Q12_11.Account merchant = new Q12_11.Account(2, 10_000);
        Q12_11.Payments payments = new Q12_11.OrderedPayments();

        Threads.runConcurrently(8, () -> {
            for (int i = 0; i < 2_000; i++) {
                record(null, () -> {
                    payments.pay(customer, merchant, 5);
                    payments.refund(merchant, customer, 5);
                });
            }
        });

        assertThat(customer.balanceCents()).isEqualTo(10_000);
        assertThat(merchant.balanceCents()).isEqualTo(10_000);
        assertThat(customer.lock().isLocked()).isFalse();
        assertThat(merchant.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("Q12.15 · a logging update function: value exactly 4,000, at least 4,000 lines; after the call, 4,000")
    void q12_15() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_15.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(2);
        Matcher inside = Pattern.compile("inside the function: value 4000, log lines (\\d+)")
                .matcher(result.lines().get(0));
        assertThat(inside.matches()).as(result.lines().get(0)).isTrue();
        assertThat(Integer.parseInt(inside.group(1))).isGreaterThanOrEqualTo(4_000); // the permitted set: >= 4,000
        assertThat(result.lines().get(1)).isEqualTo("after the call: value 4000, log lines 4000");
    }

    private interface Transfer {
        void run() throws InterruptedException;
    }

    // Runs the transfer; with a holder, records how it ended instead of throwing.
    private static void record(AtomicReference<Throwable> ended, Transfer transfer) {
        try {
            transfer.run();
        } catch (InterruptedException e) {
            if (ended == null) {
                throw new IllegalStateException(e);
            }
            ended.set(e);
        }
    }

    private static void awaitBarrier(CyclicBarrier barrier) throws InterruptedException {
        try {
            barrier.await();
        } catch (BrokenBarrierException e) {
            throw new IllegalStateException(e);
        }
    }

    // Polls findDeadlockedThreads (troubleshooting only, never per request) until a cycle appears, within a bound.
    private static long[] awaitCycle() throws InterruptedException {
        long deadline = System.nanoTime() + Threads.DEFAULT_BOUND.toNanos();
        long[] cycle;
        while ((cycle = THREADS.findDeadlockedThreads()) == null) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("no deadlock cycle within " + Threads.DEFAULT_BOUND);
            }
            Thread.sleep(5);
        }
        return cycle;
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
