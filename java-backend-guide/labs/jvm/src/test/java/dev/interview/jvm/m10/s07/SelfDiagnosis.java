package dev.interview.jvm.m10.s07;

import java.lang.management.ManagementFactory;
import java.util.Comparator;

// Child main (ChildJvm, argument monitors or locks): a JVM that deadlocks two of its own threads and reports the
// cycle through ThreadMXBean, the way a watchdog inside a service would. A child, because a monitor deadlock can
// never be undone and must not stay in the test JVM, where it would change what other tests' deadlock checks see.
public final class SelfDiagnosis {

    private SelfDiagnosis() {}

    public static void main(String[] args) {
        var threads = ManagementFactory.getThreadMXBean();
        System.out.println("before=" + (threads.findDeadlockedThreads() == null ? "null" : "array"));

        boolean locks = args.length > 0 && args[0].equals("locks");
        Deadlocks.Pair pair = locks ? Deadlocks.onReentrantLocks() : Deadlocks.onMonitors();
        Thread.State stuck = locks ? Thread.State.WAITING : Thread.State.BLOCKED;
        ThreadStates.await(pair.first(), stuck);
        ThreadStates.await(pair.second(), stuck);

        new DeadlockDetector(threads)
                .find().stream()
                        .sorted(Comparator.comparing(DeadlockDetector.DeadlockedThread::name))
                        .forEach(thread -> System.out.println(thread.name() + " " + thread.state() + " waits-for="
                                + lockClass(thread.waitingFor()) + " held-by=" + thread.heldBy()));
        long[] monitorsOnly = threads.findMonitorDeadlockedThreads();
        System.out.println("monitors-only=" + (monitorsOnly == null ? 0 : monitorsOnly.length));
    }

    // ThreadInfo.getLockName() is "<class name>@<identity hash in hex>"; the hash changes on every run.
    private static String lockClass(String lockName) {
        return lockName.substring(0, lockName.indexOf('@'));
    }
}
