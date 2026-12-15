package dev.interview.jvm.m10.ex2;

import dev.interview.jvm.m10.support.RunningJvm;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

// Child main for Exercise 10.2 criteria 5 and 6: three "pricing-N" threads spin in PriceLoop.spin (RUNNABLE, CPU
// time growing) and "settlement" waits forever on a latch nobody counts down (WAITING, CPU time flat). It prints the
// ready line once every thread is where the tests expect it, then waits to be killed (RunningJvm.close()). All its
// threads are daemons, so the five-minute cap ends an orphan.
public final class HotLoopService {

    static final int PRICERS = 3;
    static final String PRICER = "pricing-";
    static final String SETTLEMENT = "settlement";

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private HotLoopService() {}

    public static void main(String[] args) throws InterruptedException {
        var neverOpened = new CountDownLatch(1);
        Thread settlement = start(SETTLEMENT, () -> awaitQuietly(neverOpened));
        List<Thread> pricers = new ArrayList<>();
        for (int i = 1; i <= PRICERS; i++) {
            pricers.add(start(PRICER + i, PriceLoop::spin));
        }
        awaitUntil(settlement, () -> settlement.getState() == Thread.State.WAITING);
        pricers.forEach(pricer -> awaitUntil(pricer, () -> inSpin(pricer)));
        System.out.println(RunningJvm.READY);
        TimeUnit.MINUTES.sleep(5);
    }

    static final class PriceLoop {

        private PriceLoop() {}

        // A loop with no calls in it: a dump finds the thread in this frame whenever it stops it.
        static long spin() {
            long price = 1;
            while (price != 0) {
                price = price * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L;
            }
            return price;
        }
    }

    private static boolean inSpin(Thread thread) {
        StackTraceElement[] stack = thread.getStackTrace();
        return stack.length > 0 && stack[0].getMethodName().equals("spin");
    }

    private static void awaitUntil(Thread thread, java.util.function.BooleanSupplier condition) {
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException(thread.getName() + " is not ready: " + thread.getState());
            }
            LockSupport.parkNanos(Duration.ofMillis(5).toNanos());
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Thread start(String name, Runnable body) {
        return Thread.ofPlatform().name(name).daemon().start(body);
    }
}
