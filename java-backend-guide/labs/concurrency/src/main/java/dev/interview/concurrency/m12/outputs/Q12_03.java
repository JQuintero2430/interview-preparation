package dev.interview.concurrency.m12.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.ReentrantLock;

// Q12.03 (bug hunt): three classes under review, each with a lock-handling bug, and the fixed versions.
// Q12OutputsTest demonstrates each bug and each fix.
public final class Q12_03 {

    private Q12_03() {}

    // Under review (1 of 3): a singleton called by request threads.
    public static final class SeatReservations {
        private final ReentrantLock lock = new ReentrantLock();
        private int free;

        public SeatReservations(int free) {
            this.free = free;
        }

        public boolean reserve(int seats) {
            lock.lock();
            if (seats > free) {
                return false;
            }
            free -= seats;
            lock.unlock();
            return true;
        }

        ReentrantLock lock() {
            return lock;
        }
    }

    // Under review (2 of 3): called by request threads that are interrupted when their client goes away.
    public static final class AuditTrail {
        private final ReentrantLock lock = new ReentrantLock();
        private final List<String> entries = new ArrayList<>();

        public void append(String entry) throws InterruptedException {
            try {
                lock.lockInterruptibly();
                entries.add(entry);
            } finally {
                lock.unlock();
            }
        }

        public int size() {
            lock.lock();
            try {
                return entries.size();
            } finally {
                lock.unlock();
            }
        }
    }

    // Under review (3 of 3): called by an admin endpoint; only one export may run at a time.
    public static final class ExportJob {
        private final ReentrantLock lock = new ReentrantLock();

        public CompletableFuture<Void> start(Runnable work, Executor executor) {
            lock.lock();
            return CompletableFuture.runAsync(work, executor).whenComplete((ignored, failure) -> lock.unlock());
        }

        ReentrantLock lock() {
            return lock;
        }
    }

    // Fix 1: lock() as the last statement before try, unlock() as the first statement of finally.
    public static final class FixedSeatReservations {
        private final ReentrantLock lock = new ReentrantLock();
        private int free;

        public FixedSeatReservations(int free) {
            this.free = free;
        }

        public boolean reserve(int seats) {
            lock.lock();
            try {
                if (seats > free) {
                    return false;
                }
                free -= seats;
                return true;
            } finally {
                lock.unlock();
            }
        }

        ReentrantLock lock() {
            return lock;
        }
    }

    // Fix 2: a failed acquire throws before the try, so the InterruptedException reaches the caller.
    public static final class FixedAuditTrail {
        private final ReentrantLock lock = new ReentrantLock();
        private final List<String> entries = new ArrayList<>();

        public void append(String entry) throws InterruptedException {
            lock.lockInterruptibly();
            try {
                entries.add(entry);
            } finally {
                lock.unlock();
            }
        }

        public int size() {
            lock.lock();
            try {
                return entries.size();
            } finally {
                lock.unlock();
            }
        }
    }

    // Fix 3: "one export at a time" across threads needs a permit, not an owned lock: any thread may release it.
    public static final class FixedExportJob {
        private final Semaphore running = new Semaphore(1);

        public CompletableFuture<Void> start(Runnable work, Executor executor) {
            if (!running.tryAcquire()) {
                return CompletableFuture.failedFuture(new IllegalStateException("an export is already running"));
            }
            try {
                return CompletableFuture.runAsync(work, executor).whenComplete((ignored, failure) -> running.release());
            } catch (RuntimeException e) { // for example RejectedExecutionException from the executor
                running.release();
                throw e;
            }
        }
    }
}
