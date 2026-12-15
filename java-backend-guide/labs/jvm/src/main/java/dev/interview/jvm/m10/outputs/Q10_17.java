package dev.interview.jvm.m10.outputs;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

// Q10.17: an inventory service whose order worker and ledger flusher take the stock monitor and the ledger lock in
// opposite orders. A latch makes each hold its first lock before it asks for the second, so the deadlock always
// forms. Then traffic arrives: three request threads want the stock monitor and a report job wants the ledger lock.
// main prints "ready" once every thread is stuck and waits to be killed (the test points jcmd at it); the cap only
// ends an orphan. All threads are daemon threads, because nothing can ever release them.
public final class Q10_17 {

    static final class Stock {
        int available = 100;
    }

    static final class Ledger {
        final ReentrantLock lock = new ReentrantLock();
        long entries;
    }

    private static final Stock STOCK = new Stock();
    private static final Ledger LEDGER = new Ledger();
    private static final CountDownLatch BOTH_HOLD_ONE = new CountDownLatch(2);

    private Q10_17() {}

    // Order path: stock first, then the ledger.
    static void reserve() {
        synchronized (STOCK) {
            STOCK.available--;
            arriveAndAwait();
            LEDGER.lock.lock();
            try {
                LEDGER.entries++;
            } finally {
                LEDGER.lock.unlock();
            }
        }
    }

    // Flush path: the ledger first, then stock.
    static void flush() {
        LEDGER.lock.lock();
        try {
            arriveAndAwait();
            synchronized (STOCK) {
                LEDGER.entries = STOCK.available;
            }
        } finally {
            LEDGER.lock.unlock();
        }
    }

    // Request path: only reads the stock.
    static int checkStock() {
        synchronized (STOCK) {
            return STOCK.available;
        }
    }

    // Reporting path: only reads the ledger.
    static long monthlyReport() {
        LEDGER.lock.lock();
        try {
            return LEDGER.entries;
        } finally {
            LEDGER.lock.unlock();
        }
    }

    public static void main(String[] args) throws InterruptedException {
        Thread worker = start("order-worker-1", Q10_17::reserve);
        Thread flusher = start("ledger-flusher", Q10_17::flush);
        awaitState(worker, Thread.State.WAITING);
        awaitState(flusher, Thread.State.BLOCKED);
        List<Thread> traffic = List.of(
                start("http-nio-8080-exec-1", Q10_17::checkStock),
                start("http-nio-8080-exec-2", Q10_17::checkStock),
                start("http-nio-8080-exec-3", Q10_17::checkStock),
                start("report-job", Q10_17::monthlyReport));
        for (Thread thread : traffic) {
            awaitState(thread, thread.getName().equals("report-job") ? Thread.State.WAITING : Thread.State.BLOCKED);
        }
        System.out.println("ready");
        TimeUnit.MINUTES.sleep(5);
    }

    private static Thread start(String name, Runnable body) {
        return Thread.ofPlatform().name(name).daemon().start(body);
    }

    private static void arriveAndAwait() {
        BOTH_HOLD_ONE.countDown();
        try {
            BOTH_HOLD_ONE.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // Polls the state with a deadline: a thread's state is only observable, there is no event to wait for.
    private static void awaitState(Thread thread, Thread.State expected) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (thread.getState() != expected) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException(thread.getName() + " is " + thread.getState() + ", not " + expected);
            }
            TimeUnit.MILLISECONDS.sleep(5);
        }
    }
}
