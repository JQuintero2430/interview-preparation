package dev.interview.concurrency.m12.outputs;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

// Q12.07: LockSupport keeps at most one permit per thread. An unpark before the park is remembered, a second unpark
// adds nothing, and park on an interrupted thread returns at once without throwing.
public final class Q12_07 {

    private static final long ONE_MINUTE = TimeUnit.MINUTES.toNanos(1);
    private static final long AT_ONCE = TimeUnit.SECONDS.toNanos(10);
    private static volatile boolean firstParkReturned;
    private static volatile boolean released;

    private Q12_07() {}

    public static void main(String[] args) throws InterruptedException {
        Thread main = Thread.currentThread();

        LockSupport.unpark(main); // no park yet: the permit is stored
        System.out.println("unpark, then parkNanos(1 min) returns at once: " + parksBriefly());

        Thread worker = new Thread(Q12_07::twoUnparksThenTwoParks, "worker");
        worker.start();
        awaitParkedAfterFirstPark(worker);
        System.out.println("two unparks, then two parks: first returned=" + firstParkReturned + ", worker is now "
                + worker.getState());
        released = true;
        LockSupport.unpark(worker);
        worker.join();

        main.interrupt();
        System.out.println("interrupted, then parkNanos(1 min) returns at once: " + parksBriefly());
        System.out.println("interrupt status after park: " + main.isInterrupted());
        System.out.println("parkNanos(1 min) again returns at once: " + parksBriefly());
        System.out.println("Thread.interrupted(): " + Thread.interrupted() + ", then " + main.isInterrupted());
    }

    private static boolean parksBriefly() {
        long start = System.nanoTime();
        LockSupport.parkNanos(ONE_MINUTE);
        return System.nanoTime() - start < AT_ONCE;
    }

    private static void twoUnparksThenTwoParks() {
        Thread self = Thread.currentThread();
        LockSupport.unpark(self);
        LockSupport.unpark(self); // still one permit, not two
        LockSupport.park(); // consumes the permit and returns at once
        firstParkReturned = true;
        while (!released) {
            LockSupport.park(); // no permit left: parks until main unparks it
        }
    }

    private static void awaitParkedAfterFirstPark(Thread worker) throws InterruptedException {
        long deadline = System.nanoTime() + AT_ONCE;
        while (!(firstParkReturned && worker.getState() == Thread.State.WAITING)) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("worker did not park: " + worker.getState());
            }
            Thread.sleep(1);
        }
    }
}
