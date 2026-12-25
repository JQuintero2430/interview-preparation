package dev.interview.concurrency.m12.outputs;

import java.util.concurrent.locks.ReentrantLock;

// Q12.02: tryLock() by the owner re-enters, tryLock() by another thread fails at once, and the hold count tells how
// many unlock() calls the owner still owes.
public final class Q12_02 {

    private Q12_02() {}

    public static void main(String[] args) throws InterruptedException {
        ReentrantLock lock = new ReentrantLock();

        lock.lock();
        System.out.println("owner tryLock(): " + lock.tryLock());
        System.out.println("owner hold count: " + lock.getHoldCount());

        Thread other = new Thread(
                () -> {
                    System.out.println("other tryLock(): " + lock.tryLock());
                    System.out.println("other hold count: " + lock.getHoldCount());
                },
                "other");
        other.start();
        other.join();

        lock.unlock();
        System.out.println("after one unlock(): locked=" + lock.isLocked() + ", hold count " + lock.getHoldCount());
        lock.unlock();
        System.out.println("after two unlock(): locked=" + lock.isLocked() + ", hold count " + lock.getHoldCount());

        try {
            lock.unlock();
        } catch (IllegalMonitorStateException e) {
            System.out.println("third unlock(): " + e);
        }
    }
}
