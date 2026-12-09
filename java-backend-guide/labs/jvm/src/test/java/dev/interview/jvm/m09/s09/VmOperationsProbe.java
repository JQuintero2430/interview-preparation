package dev.interview.jvm.m09.s09;

import java.lang.management.ManagementFactory;

// Child JVM main: three calls that are not garbage collection, each printed before it runs, so the test can match
// the -Xlog:safepoint line that follows each marker.
public final class VmOperationsProbe {

    private VmOperationsProbe() {}

    public static void main(String[] args) {
        var threads = ManagementFactory.getThreadMXBean();
        System.out.println("step: Thread.getAllStackTraces");
        Thread.getAllStackTraces();
        System.out.println("step: ThreadMXBean.dumpAllThreads");
        threads.dumpAllThreads(true, true);
        System.out.println("step: ThreadMXBean.findDeadlockedThreads");
        threads.findDeadlockedThreads();
        System.out.println("step: end");
    }
}
