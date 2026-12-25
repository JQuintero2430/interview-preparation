package dev.interview.concurrency.m12.s12;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;

// Child JVM main for ThreadContentionTest: prints the contention-monitoring defaults of a fresh JVM, before any
// code in it has touched them.
public final class ContentionDefaultsProbe {

    private ContentionDefaultsProbe() {}

    public static void main(String[] args) {
        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        ThreadInfo self = threads.getThreadInfo(Thread.currentThread().threadId());
        System.out.println("supported=" + threads.isThreadContentionMonitoringSupported());
        System.out.println("enabled=" + threads.isThreadContentionMonitoringEnabled());
        System.out.println("blockedTime=" + self.getBlockedTime());
        System.out.println("waitedTime=" + self.getWaitedTime());
    }
}
