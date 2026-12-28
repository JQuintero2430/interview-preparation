package dev.interview.concurrency.m12.s01;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

// Child JVM main for FairnessTest (M12 §1), run with one virtual-thread carrier. The waiter is a virtual thread
// queued on a fair lock; a spinning virtual thread then occupies the only carrier, so after main (a platform thread)
// releases the lock, the waiter is unparked but cannot run. That freezes the moment "lock free, waiter queued", in
// which the untimed tryLock() takes the lock anyway and tryLock(0, SECONDS) refuses because a thread is queued.
public final class BargingProbe {

    private static volatile boolean stopSpinning;

    public static void main(String[] args) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock(true);
        CountDownLatch spinning = new CountDownLatch(1);
        boolean[] waiterAcquired = new boolean[1];

        lock.lock();
        Thread waiter = Thread.ofVirtual().start(() -> {
            lock.lock();
            waiterAcquired[0] = true; // reached only after main's barging hold is released
            lock.unlock();
        });
        System.out.println("waiter queued: " + awaitQueued(lock, waiter));
        Thread spinner = Thread.ofVirtual().start(() -> {
            spinning.countDown();
            while (!stopSpinning) {
                Thread.onSpinWait(); // never parks or yields, so the carrier stays busy
            }
        });
        spinning.await(5, TimeUnit.SECONDS);

        lock.unlock(); // unparks the waiter, which has no carrier to run on
        System.out.println("lock free, waiter still queued: " + (!lock.isLocked() && lock.hasQueuedThread(waiter)));
        boolean timedZero = lock.tryLock(0, TimeUnit.SECONDS);
        System.out.println("tryLock(0, SECONDS): " + timedZero);
        boolean untimed = lock.tryLock();
        System.out.println("tryLock(): " + untimed);
        if (timedZero) {
            lock.unlock();
        }
        if (untimed) {
            lock.unlock();
        }

        stopSpinning = true;
        spinner.join(Duration.ofSeconds(5));
        boolean waiterEnded = waiter.join(Duration.ofSeconds(5)); // join's own result, not isAlive() (HOUSE-39)
        System.out.println("waiter acquired after the barging thread: " + (waiterAcquired[0] && waiterEnded));
    }

    private static boolean awaitQueued(ReentrantLock lock, Thread waiter) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!lock.hasQueuedThread(waiter) || waiter.getState() != Thread.State.WAITING) {
            if (System.nanoTime() - deadline > 0) {
                return false;
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        return true;
    }
}
