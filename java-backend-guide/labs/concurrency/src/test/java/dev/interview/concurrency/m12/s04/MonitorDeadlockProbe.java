package dev.interview.concurrency.m12.s04;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;

// M12 §4, run in a child JVM by DeadlockDetectionTest: two daemon threads deadlock on two monitors, which nothing
// can break from outside. main prints what both detector methods report and returns; the deadlocked threads are
// daemons, so the JVM exits anyway (JLS §12.8).
public final class MonitorDeadlockProbe {

    private static final Duration BOUND = Duration.ofSeconds(5);

    private MonitorDeadlockProbe() {}

    public static void main(String[] args) {
        Object a = new Object();
        Object b = new Object();
        CyclicBarrier bothHoldOne = new CyclicBarrier(2);
        startDaemon("holds-a", a, b, bothHoldOne);
        startDaemon("holds-b", b, a, bothHoldOne);
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        long[] cycle = awaitCycle(threads);
        System.out.println("findDeadlockedThreads: " + names(threads, cycle));
        System.out.println("findMonitorDeadlockedThreads: " + names(threads, threads.findMonitorDeadlockedThreads()));
    }

    private static void startDaemon(String name, Object first, Object second, CyclicBarrier bothHoldOne) {
        Thread.ofPlatform().name(name).daemon().start(() -> {
            synchronized (first) {
                await(bothHoldOne);
                synchronized (second) {
                    System.out.println(name + " got both monitors"); // never printed
                }
            }
        });
    }

    private static long[] awaitCycle(ThreadMXBean threads) {
        long deadline = System.nanoTime() + BOUND.toNanos();
        long[] cycle;
        while ((cycle = threads.findDeadlockedThreads()) == null) {
            if (System.nanoTime() - deadline >= 0) {
                System.out.println("no cycle within " + BOUND);
                System.exit(2);
            }
            LockSupport.parkNanos(Duration.ofMillis(1).toNanos());
        }
        return cycle;
    }

    private static String names(ThreadMXBean threads, long[] ids) {
        if (ids == null) {
            return "null";
        }
        return Arrays.stream(threads.getThreadInfo(ids))
                .filter(Objects::nonNull)
                .map(info -> info.getThreadName())
                .sorted()
                .collect(Collectors.joining(","));
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (InterruptedException | BrokenBarrierException e) {
            throw new IllegalStateException(e);
        }
    }
}
