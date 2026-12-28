package dev.interview.concurrency.m12.ex1;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m11.support.ThreadStates;
import dev.interview.concurrency.m12.support.Threads;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// Exercise 12.1: one test (or more) per acceptance criterion, each named "Ex12.1 · (k) …". Threads are coordinated
// with latches and barriers, waits are checked with bounded polls, and every thread a test starts is a daemon that the
// test joins with a bound (M12 plan §1).
class AccountServiceTest {

    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final Duration BOUND = Duration.ofSeconds(2);

    private static final int ACCOUNTS = 10;
    private static final int TRANSFER_THREADS = 8;
    private static final int TRANSFERS_PER_THREAD = 10_000;
    private static final long MAX_AMOUNT = 100;
    // Never runs out: at most 8 × 10,000 × 100 = 8,000,000 cents can leave one account.
    private static final long OPENING = 10_000_000;

    private final AccountService service = new AccountService(new GlobalOrderLocking());

    @RepeatedTest(10)
    @DisplayName("Ex12.1 · (1) 8 threads × 10,000 random transfers among 10 accounts finish within 10 s,"
            + " deadlock-free, and conserve the total")
    void randomTransfersConserveTheTotal() throws InterruptedException {
        Account[] accounts = new Account[ACCOUNTS];
        for (int i = 0; i < ACCOUNTS; i++) {
            accounts[i] = new Account(i, OPENING);
        }
        AtomicLongArray expectedDelta = new AtomicLongArray(ACCOUNTS);

        Threads.runConcurrently(
                TRANSFER_THREADS, Duration.ofSeconds(10), () -> transferRandomly(accounts, expectedDelta));

        for (int i = 0; i < ACCOUNTS; i++) {
            assertThat(accounts[i].balanceCents()).isEqualTo(OPENING + expectedDelta.get(i));
            assertThat(accounts[i].lock().isLocked()).isFalse();
        }
        long total = Arrays.stream(accounts).mapToLong(Account::balanceCents).sum();
        assertThat(total).isEqualTo(ACCOUNTS * OPENING);
        assertThat(THREADS.findDeadlockedThreads()).isNull();
    }

    @Test
    @DisplayName("Ex12.1 · (2) a transfer to the same account moves nothing and takes its lock once")
    void selfTransferTakesTheLockOnce() throws InterruptedException {
        Account account = new Account(1, 5_000);

        try (HeldLocks held = new GlobalOrderLocking().lockBoth(account, account)) {
            assertThat(account.lock().getHoldCount()).isEqualTo(1);
        }
        assertThat(account.lock().isLocked()).isFalse();

        service.transfer(account, account, 1_000);
        assertThat(service.tryTransfer(account, account, 1_000, BOUND)).isTrue();
        assertThat(account.balanceCents()).isEqualTo(5_000);
        assertThat(account.lock().isLocked()).isFalse();

        // The contrast: "lock from, then to" takes the same lock twice. Reentrancy hides it here; with a
        // non-reentrant lock (a Semaphore(1), a StampedLock write lock) the thread would wait for itself forever.
        try (HeldLocks held = new NaiveLocking().lockBoth(account, account)) {
            assertThat(account.lock().getHoldCount()).isEqualTo(2);
        }
        assertThat(account.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("Ex12.1 · (2) two different accounts that share an id are refused before any lock is taken")
    void twoAccountsSharingAnIdAreRefused() {
        Account a = new Account(7, 5_000);
        Account b = new Account(7, 5_000);

        assertThatThrownBy(() -> service.transfer(a, b, 1_000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("two accounts share id 7: no lock order between them");
        assertThat(a.lock().isLocked()).isFalse();
        assertThat(b.lock().isLocked()).isFalse();
        assertThat(a.balanceCents()).isEqualTo(5_000);
        assertThat(b.balanceCents()).isEqualTo(5_000);
    }

    @ParameterizedTest(name = "another thread holds the {0} account")
    @ValueSource(strings = {"source", "destination"})
    @DisplayName("Ex12.1 · (3) tryTransfer returns false within its bound while another thread holds one of the"
            + " locks, and moves nothing")
    void tryTransferGivesUpWithinItsBound(String heldSide) throws InterruptedException {
        Account source = new Account(1, 5_000);
        Account destination = new Account(2, 5_000);
        Account held = heldSide.equals("source") ? source : destination;
        Account other = held == source ? destination : source;
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = Threads.startDaemon("holder", () -> holdUntil(held, locked, release));
        try {
            locked.await();
            long start = System.nanoTime();

            boolean moved = service.tryTransfer(source, destination, 1_000, Duration.ofMillis(100));

            Duration elapsed = Duration.ofNanos(System.nanoTime() - start);
            assertThat(moved).isFalse();
            assertThat(elapsed).isBetween(Duration.ofMillis(100), BOUND);
            assertThat(other.lock().isLocked()).isFalse(); // the lock it did get was given back
        } finally {
            release.countDown();
        }
        Threads.joinAll(BOUND, holder);
        assertThat(source.balanceCents()).isEqualTo(5_000);
        assertThat(destination.balanceCents()).isEqualTo(5_000);

        assertThat(service.tryTransfer(source, destination, 1_000, BOUND)).isTrue(); // free again: it goes through
        assertThat(source.balanceCents()).isEqualTo(4_000);
        assertThat(destination.balanceCents()).isEqualTo(6_000);
    }

    @ParameterizedTest(name = "waiting for its {0} lock")
    @ValueSource(strings = {"first", "second"})
    @DisplayName("Ex12.1 · (4) interrupting a thread that waits inside transfer ends the call with"
            + " InterruptedException within 2 s, holding no lock")
    void waitingTransferCanBeCancelled(String waitingFor) throws InterruptedException {
        Account lower = new Account(1, 5_000);
        Account higher = new Account(2, 5_000);
        Account held = waitingFor.equals("first") ? lower : higher; // the order is lower id first
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread holder = Threads.startDaemon("holder", () -> holdUntil(held, locked, release));
        try {
            locked.await();
            Thread transferrer = Threads.startDaemon(
                    "transferrer", () -> transferCatching(service, higher, lower, ended)); // either direction
            ThreadStates.awaitState(transferrer, Thread.State.WAITING);
            assertThat(held.lock().hasQueuedThread(transferrer)).isTrue();

            transferrer.interrupt();

            Threads.joinAll(BOUND, transferrer);
            assertThat(ended.get()).isInstanceOf(InterruptedException.class);
            Account notHeld = held == lower ? higher : lower;
            assertThat(notHeld.lock().isLocked()).isFalse();
        } finally {
            release.countDown();
        }
        Threads.joinAll(BOUND, holder);
        assertThat(lower.lock().isLocked()).isFalse();
        assertThat(higher.lock().isLocked()).isFalse();
        assertThat(lower.balanceCents()).isEqualTo(5_000);
        assertThat(higher.balanceCents()).isEqualTo(5_000);
    }

    @Test
    @DisplayName("Ex12.1 · (5) insufficient funds throws InsufficientFundsException, moves nothing and leaves both"
            + " locks released, whichever account is locked first")
    void insufficientFundsMovesNothing() {
        Account lower = new Account(1, 500);
        Account higher = new Account(2, 300);

        assertThatThrownBy(() -> service.transfer(lower, higher, 501))
                .isInstanceOfSatisfying(InsufficientFundsException.class, e -> {
                    assertThat(e.accountId()).isEqualTo(1);
                    assertThat(e.balanceCents()).isEqualTo(500);
                    assertThat(e.requestedCents()).isEqualTo(501);
                });
        assertThatThrownBy(() -> service.tryTransfer(higher, lower, 301, BOUND))
                .isInstanceOf(InsufficientFundsException.class)
                .hasMessage("account 2 holds 300 cents, 301 requested");

        assertThat(lower.balanceCents()).isEqualTo(500);
        assertThat(higher.balanceCents()).isEqualTo(300);
        assertThat(lower.lock().isLocked()).isFalse();
        assertThat(higher.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("Ex12.1 · (5) a deposit that would overflow is refused the same way: nothing moves, no lock is held")
    void overflowingDepositMovesNothing() {
        Account source = new Account(1, 500);
        Account full = new Account(2, Long.MAX_VALUE);

        assertThatThrownBy(() -> service.transfer(source, full, 1)).isInstanceOf(ArithmeticException.class);

        assertThat(source.balanceCents()).isEqualTo(500);
        assertThat(full.balanceCents()).isEqualTo(Long.MAX_VALUE);
        assertThat(source.lock().isLocked()).isFalse();
        assertThat(full.lock().isLocked()).isFalse();
    }

    @Test
    @DisplayName("Ex12.1 · (6) the naive order deadlocks two opposite transfers; ThreadMXBean finds the cycle and"
            + " interrupting both threads releases it")
    void naiveOrderDeadlocks() throws InterruptedException {
        CyclicBarrier bothHoldOne = new CyclicBarrier(2);
        Account a = new Account(1, 5_000, new AligningLock(bothHoldOne));
        Account b = new Account(2, 5_000, new AligningLock(bothHoldOne));
        AccountService naive = new AccountService(new NaiveLocking());
        AtomicReference<Throwable> endedAtoB = new AtomicReference<>();
        AtomicReference<Throwable> endedBtoA = new AtomicReference<>();
        Thread aToB = Threads.startDaemon("a-to-b", () -> transferCatching(naive, a, b, endedAtoB));
        Thread bToA = Threads.startDaemon("b-to-a", () -> transferCatching(naive, b, a, endedBtoA));
        try {
            long[] cycle = awaitCycle();
            assertThat(cycle).containsExactlyInAnyOrder(aToB.threadId(), bToA.threadId());
            assertThat(aToB.getState()).isEqualTo(Thread.State.WAITING);
            assertThat(bToA.getState()).isEqualTo(Thread.State.WAITING);
        } finally {
            aToB.interrupt(); // lockInterruptibly is the way out of the cycle
            bToA.interrupt();
        }
        Threads.joinAll(BOUND, aToB, bToA);
        assertThat(endedAtoB.get()).isInstanceOf(InterruptedException.class);
        assertThat(endedBtoA.get()).isInstanceOf(InterruptedException.class);
        assertThat(a.lock().isLocked()).isFalse();
        assertThat(b.lock().isLocked()).isFalse();
        assertThat(a.balanceCents()).isEqualTo(5_000);
        assertThat(b.balanceCents()).isEqualTo(5_000);
        assertThat(THREADS.findDeadlockedThreads()).isNull();
    }

    private void transferRandomly(Account[] accounts, AtomicLongArray expectedDelta) {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int n = 0; n < TRANSFERS_PER_THREAD; n++) {
            int from = random.nextInt(ACCOUNTS);
            int to = random.nextInt(ACCOUNTS); // sometimes the same account: (2) says it moves nothing
            long amount = random.nextLong(1, MAX_AMOUNT + 1);
            try {
                service.transfer(accounts[from], accounts[to], amount);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            if (from != to) {
                expectedDelta.addAndGet(from, -amount);
                expectedDelta.addAndGet(to, amount);
            }
        }
    }

    private static void holdUntil(Account account, CountDownLatch locked, CountDownLatch release) {
        account.lock().lock();
        try {
            locked.countDown();
            release.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            account.lock().unlock();
        }
    }

    private static void transferCatching(
            AccountService service, Account from, Account to, AtomicReference<Throwable> ended) {
        try {
            service.transfer(from, to, 1_000);
        } catch (Throwable e) {
            ended.set(e);
        }
    }

    private static long[] awaitCycle() {
        long deadline = System.nanoTime() + ThreadStates.DEFAULT_TIMEOUT.toNanos();
        long[] cycle;
        while ((cycle = THREADS.findDeadlockedThreads()) == null) {
            if (System.nanoTime() - deadline >= 0) {
                throw new AssertionError("no deadlock found within " + ThreadStates.DEFAULT_TIMEOUT);
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        return cycle;
    }
}
