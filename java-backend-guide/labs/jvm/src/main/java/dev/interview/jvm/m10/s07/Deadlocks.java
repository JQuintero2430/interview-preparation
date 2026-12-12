package dev.interview.jvm.m10.s07;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

// Builds the two deadlocks a thread dump reports: one on object monitors (synchronized) and one on ownable
// synchronizers (ReentrantLock). A latch makes each thread hold its first lock before it asks for the second, so
// the deadlock always forms instead of depending on scheduling. The threads are daemon threads: nothing can ever
// release them, and the JVM must still be able to exit.
public final class Deadlocks {

    public static final String TRANSFER_A_TO_B = "transfer-a-to-b";
    public static final String TRANSFER_B_TO_A = "transfer-b-to-a";
    public static final String LEDGER_1 = "ledger-1";
    public static final String LEDGER_2 = "ledger-2";

    private Deadlocks() {}

    public record Pair(Thread first, Thread second) {}

    public static Pair onMonitors() {
        var a = new Account("A", 100);
        var b = new Account("B", 100);
        var bothHoldOne = new CountDownLatch(2);
        Runnable meet = () -> arriveAndAwait(bothHoldOne);
        return new Pair(
                start(TRANSFER_A_TO_B, () -> a.transferTo(b, 10, meet)),
                start(TRANSFER_B_TO_A, () -> b.transferTo(a, 10, meet)));
    }

    public static Pair onReentrantLocks() {
        var first = new ReentrantLock();
        var second = new ReentrantLock();
        var bothHoldOne = new CountDownLatch(2);
        return new Pair(
                start(LEDGER_1, () -> lockBoth(first, second, bothHoldOne)),
                start(LEDGER_2, () -> lockBoth(second, first, bothHoldOne)));
    }

    private static void lockBoth(Lock held, Lock wanted, CountDownLatch bothHoldOne) {
        held.lock();
        try {
            arriveAndAwait(bothHoldOne);
            wanted.lock();
            wanted.unlock();
        } finally {
            held.unlock();
        }
    }

    private static Thread start(String name, Runnable body) {
        return Thread.ofPlatform().name(name).daemon().start(body);
    }

    private static void arriveAndAwait(CountDownLatch latch) {
        latch.countDown();
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
