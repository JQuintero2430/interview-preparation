package dev.interview.concurrency.m12.outputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import dev.interview.testsupport.ChildJvm;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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

    @Test
    @DisplayName("Q12.21 · a memoizing loader that calls the same map: the outcome depends on where the keys land")
    void q12_21() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_21.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines())
                .containsExactly(
                        "ConcurrentHashMap fib(13): 233, cached 12",
                        "ConcurrentHashMap fib(14): java.lang.IllegalStateException: Recursive update, cached 12",
                        "ConcurrentHashMap fib(20): java.lang.IllegalStateException: Recursive update, cached 0",
                        "HashMap fib(20): java.util.ConcurrentModificationException, cached 1",
                        "loaded outside the map fib(20): 6765, cached 19");
    }

    @Test
    @DisplayName("Q12.21 · with initial capacity 64 (128 bins) the same loader computes fib(90) without an exception")
    void q12_21_largerTableHidesTheRecursion() {
        Q12_21.Memo memo = new Q12_21.Memo(new ConcurrentHashMap<>(64));

        // Keys 2..90 land in 89 distinct bins and stay below the resize threshold of 96, so no nested call ever
        // meets a reserved bin: the Javadoc rule is broken just the same, and nothing reports it.
        assertThat(memo.fib(90)).isEqualTo(2_880_067_194_370_816_120L);
        assertThat(memo.cached()).isEqualTo(89);
    }

    @Test
    @DisplayName(
            "Q12.22 · concurrent puts: HashMap ends in a permitted outcome, ConcurrentHashMap keeps all 40,000 keys")
    void q12_22() throws Exception {
        ChildJvm.Result result = ChildJvm.run(Q12_22.class);

        assertThat(result.exitCode()).isZero();
        assertThat(result.lines()).hasSize(2);
        // Permitted for HashMap: any size and any number of keys found up to 40,000, an exception, or not finished
        // within the bound. Which one happens is not asserted: the program has a data race.
        Matcher hashMap = Pattern.compile(
                        "HashMap: (?:size=(?<size>\\d+) found=(?<found>\\d+)|exception \\S+|unfinished)")
                .matcher(result.lines().getFirst());
        assertThat(hashMap.matches()).as(result.lines().getFirst()).isTrue();
        if (hashMap.group("size") != null) {
            assertThat(Integer.parseInt(hashMap.group("size"))).isBetween(0, 40_000);
            assertThat(Integer.parseInt(hashMap.group("found"))).isBetween(0, 40_000);
        }
        assertThat(result.lines().getLast()).isEqualTo("ConcurrentHashMap: size=40000 found=40000");
    }

    @Test
    @DisplayName(
            "Q12.26 · with the writer stalled, the unbounded queue accepts all 100,000 orders and never pushes back")
    void q12_26_unboundedQueueAcceptsEveryOrder() throws InterruptedException {
        Q12_26.OrderIngest ingest = new Q12_26.UnboundedIngest();

        for (int id = 1; id <= 100_000; id++) {
            assertThat(ingest.accept(new Q12_26.Order(id, 1_999))).isEqualTo(Q12_26.Admission.QUEUED);
        }

        assertThat(ingest.backlog()).isEqualTo(100_000); // all of it in the heap, none of it stored
        assertThat(ingest.remainingCapacity()).isEqualTo(Integer.MAX_VALUE - 100_000);
    }

    @Test
    @DisplayName("Q12.26 · fixed: a full bounded queue refuses the next order within its wait and keeps the backlog")
    void q12_26_boundedQueueRefusesWithinItsBound() throws InterruptedException {
        Q12_26.BoundedIngest ingest = new Q12_26.BoundedIngest(100, Duration.ofMillis(100));
        for (int id = 1; id <= 100; id++) {
            assertThat(ingest.accept(new Q12_26.Order(id, 1_999))).isEqualTo(Q12_26.Admission.QUEUED);
        }

        long start = System.nanoTime();
        Q12_26.Admission admission = ingest.accept(new Q12_26.Order(101, 1_999));
        Duration waited = Duration.ofNanos(System.nanoTime() - start);

        assertThat(admission).isEqualTo(Q12_26.Admission.REFUSED);
        assertThat(waited).isGreaterThanOrEqualTo(Duration.ofMillis(100)).isLessThan(Duration.ofSeconds(2));
        assertThat(ingest.backlog()).isEqualTo(100);
        assertThat(ingest.remainingCapacity()).isZero();
        assertThat(ingest.refusedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Q12.26 · fixed: a request waits TIMED_WAITING on the full queue and is queued once the writer takes")
    void q12_26_boundedQueueMakesTheRequestWait() throws InterruptedException {
        Q12_26.BoundedIngest ingest = new Q12_26.BoundedIngest(2, Duration.ofSeconds(5));
        ingest.accept(new Q12_26.Order(1, 1_999));
        ingest.accept(new Q12_26.Order(2, 1_999));
        AtomicReference<Object> outcome = new AtomicReference<>();
        Thread request = Threads.startDaemon(
                "request-3", () -> outcome.set(call(() -> ingest.accept(new Q12_26.Order(3, 1_999)))));

        ThreadStates.awaitState(request, Thread.State.TIMED_WAITING); // the back-pressure: the producer slows down
        assertThat(ingest.next().id()).isEqualTo(1); // the writer recovers and takes one

        assertThat(request.join(Duration.ofSeconds(5))).isTrue();
        assertThat(outcome.get()).isEqualTo(Q12_26.Admission.QUEUED);
        assertThat(ingest.next().id()).isEqualTo(2);
        assertThat(ingest.next().id()).isEqualTo(3);
        assertThat(ingest.refusedCount()).isZero();
    }

    @Test
    @DisplayName("Q12.29 · the released client returns its permit when the partner call fails with IOException")
    void q12_29_ioErrorsReturnTheirPermits() {
        Q12_29.PricingClient client = new Q12_29.ReleasedClient(3, sku -> {
            throw new IOException("connection reset");
        });

        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> client.quote("A-1", Duration.ofMillis(100)))
                    .isInstanceOf(IOException.class);
        }

        assertThat(client.availablePermits()).isEqualTo(3); // the path the tests covered
    }

    @Test
    @DisplayName("Q12.29 · each price the parser rejects leaks one permit; at zero, every call times out")
    void q12_29_parseErrorsLeakPermits() {
        Q12_29.PricingClient client = new Q12_29.ReleasedClient(3, PRICES::fetch);

        for (int leaked = 1; leaked <= 3; leaked++) {
            assertThatThrownBy(() -> client.quote("B-2", Duration.ofMillis(100)))
                    .isInstanceOf(NumberFormatException.class);
            assertThat(client.availablePermits()).isEqualTo(3 - leaked);
        }

        long start = System.nanoTime();
        assertThatThrownBy(() -> client.quote("A-1", Duration.ofMillis(100)))
                .isExactlyInstanceOf(TimeoutException.class)
                .hasMessage("no permit within PT0.1S");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
        assertThat(client.availablePermits()).isZero(); // and it stays at zero until a restart
    }

    @Test
    @DisplayName("Q12.29 · after the leak, a caller parks on Semaphore$NonfairSync with no owner and no call in flight")
    void q12_29_waitersParkWithNoOwner() throws InterruptedException {
        AtomicInteger inFlight = new AtomicInteger();
        Q12_29.PricingClient client = new Q12_29.ReleasedClient(2, sku -> {
            inFlight.incrementAndGet();
            try {
                return PRICES.fetch(sku);
            } finally {
                inFlight.decrementAndGet();
            }
        });
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> client.quote("B-2", Duration.ofMillis(100)))
                    .isInstanceOf(NumberFormatException.class);
        }
        AtomicReference<Object> outcome = new AtomicReference<>();
        Thread request = Threads.startDaemon(
                "request-7", () -> outcome.set(call(() -> client.quote("A-1", Duration.ofSeconds(30)))));
        try {
            ThreadStates.awaitState(request, Thread.State.TIMED_WAITING);
            ThreadInfo info = THREADS.getThreadInfo(request.threadId());
            assertThat(info.getLockName()).startsWith("java.util.concurrent.Semaphore$NonfairSync@");
            assertThat(info.getLockOwnerName()).isNull(); // a semaphore has no owner to blame
            assertThat(inFlight.get()).isZero(); // nobody is calling the partner: the permits are simply gone
        } finally {
            request.interrupt();
        }
        assertThat(request.join(Duration.ofSeconds(5))).isTrue();
        assertThat(outcome.get()).isInstanceOf(InterruptedException.class);
    }

    @Test
    @DisplayName("Q12.29 · fixed: parse errors still fail the call, every permit comes back, and good calls succeed")
    void q12_29_fixedClientKeepsItsPermits() throws Exception {
        Q12_29.PricingClient client = new Q12_29.FixedClient(3, PRICES::fetch);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> client.quote("B-2", Duration.ofMillis(100)))
                    .isInstanceOf(NumberFormatException.class);
        }

        assertThat(client.availablePermits()).isEqualTo(3);
        assertThat(client.quote("A-1", Duration.ofMillis(100))).isEqualTo(new Q12_29.Quote("A-1", 1_250));
    }

    // The partner after its change: one product's price now arrives with a decimal point.
    private static final Q12_29.PartnerApi PRICES = sku -> switch (sku) {
        case "A-1" -> "A-1:1250";
        case "B-2" -> "B-2:12.50";
        default -> throw new IOException("unknown sku " + sku);
    };

    // Runs a call and returns its result, or the exception it threw, so a test thread can hand either back.
    private static Object call(Callable<?> action) {
        try {
            return action.call();
        } catch (Exception e) {
            return e;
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
