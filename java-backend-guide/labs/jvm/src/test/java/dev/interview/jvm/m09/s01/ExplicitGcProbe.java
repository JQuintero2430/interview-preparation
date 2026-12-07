package dev.interview.jvm.m09.s01;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

// Run in a child JVM by ExplicitGcTest: prints the total collection count before and after one System.gc() call.
public final class ExplicitGcProbe {

    private ExplicitGcProbe() {}

    public static void main(String[] args) {
        long before = collections();
        System.gc();
        long after = collections();
        System.out.println("collections before=" + before + " after=" + after);
    }

    private static long collections() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(GarbageCollectorMXBean::getCollectionCount)
                .sum();
    }
}
