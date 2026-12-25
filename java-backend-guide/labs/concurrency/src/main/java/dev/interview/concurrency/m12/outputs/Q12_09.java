package dev.interview.concurrency.m12.outputs;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.concurrent.locks.StampedLock;

// Q12.09: a reader of a ReentrantReadWriteLock cannot get the write lock (tryLock fails, lockInterruptibly waits
// until interrupted), and a StampedLock optimistic read that a write overtakes fails validate and falls back.
public final class Q12_09 {

    private static final long AT_ONCE = TimeUnit.SECONDS.toNanos(10);
    private static final StampedLock POSITION = new StampedLock();
    private static double x = 1; // guarded by POSITION
    private static double y = 1; // guarded by POSITION

    private Q12_09() {}

    public static void main(String[] args) throws InterruptedException {
        ReentrantReadWriteLock rwl = new ReentrantReadWriteLock();

        rwl.readLock().lock();
        System.out.println("reader's writeLock().tryLock(): " + rwl.writeLock().tryLock());
        System.out.println(
                "reader's writeLock().tryLock(100 ms): " + rwl.writeLock().tryLock(100, TimeUnit.MILLISECONDS));
        rwl.readLock().unlock();

        AtomicReference<String> upgraderEnded = new AtomicReference<>("still waiting");
        Thread upgrader = new Thread(() -> readThenAskForWrite(rwl, upgraderEnded), "upgrader");
        upgrader.start();
        awaitQueued(rwl, upgrader);
        System.out.println("upgrader is " + upgrader.getState() + ", read holds " + rwl.getReadLockCount()
                + ", queued for the write lock: " + rwl.hasQueuedThread(upgrader));
        upgrader.interrupt(); // the only way out: nobody else can make the read count reach zero
        upgrader.join();
        System.out.println("upgrader ended with " + upgraderEnded.get() + ", read holds " + rwl.getReadLockCount());
        System.out.println(
                "no reader left, writeLock().tryLock(): " + rwl.writeLock().tryLock());
        rwl.writeLock().unlock();

        long stamp = POSITION.tryOptimisticRead();
        double seenX = x; // copied, not used before validate
        double seenY = y;
        Thread writer = new Thread(() -> moveTo(2, 2), "writer");
        writer.start();
        writer.join(); // the write lands between the copies and validate
        System.out.println("optimistic copies (" + seenX + ", " + seenY + "), validate after the write: "
                + POSITION.validate(stamp));
        System.out.println("fallback under readLock(): " + readLocked());

        long writeStamp = POSITION.writeLock();
        System.out.println("tryOptimisticRead() while a writer holds the lock: " + POSITION.tryOptimisticRead());
        POSITION.unlockWrite(writeStamp);
    }

    private static void readThenAskForWrite(ReentrantReadWriteLock rwl, AtomicReference<String> ended) {
        rwl.readLock().lock();
        try {
            rwl.writeLock().lockInterruptibly(); // waits for every reader to leave, itself included
            ended.set("the write lock");
            rwl.writeLock().unlock();
        } catch (InterruptedException e) {
            ended.set(e.getClass().getSimpleName());
        } finally {
            rwl.readLock().unlock();
        }
    }

    private static void moveTo(double newX, double newY) {
        long stamp = POSITION.writeLock();
        try {
            x = newX;
            y = newY;
        } finally {
            POSITION.unlockWrite(stamp);
        }
    }

    private static String readLocked() {
        long stamp = POSITION.readLock();
        try {
            return "(" + x + ", " + y + ")";
        } finally {
            POSITION.unlockRead(stamp);
        }
    }

    private static void awaitQueued(ReentrantReadWriteLock rwl, Thread upgrader) throws InterruptedException {
        long deadline = System.nanoTime() + AT_ONCE;
        while (!(rwl.hasQueuedThread(upgrader) && upgrader.getState() == Thread.State.WAITING)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("upgrader did not queue: " + upgrader.getState());
            }
            Thread.sleep(1);
        }
    }
}
