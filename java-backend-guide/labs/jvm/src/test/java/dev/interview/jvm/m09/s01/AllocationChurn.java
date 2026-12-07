package dev.interview.jvm.m09.s01;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;

// Run in a child JVM by GcRootsTest: allocates short-lived arrays until at least one collection has run.
public final class AllocationChurn {

    private static final long MAX_ALLOCATIONS = 50_000_000L;
    private static volatile Object sink;

    private AllocationChurn() {}

    public static void main(String[] args) {
        for (long i = 0; i < MAX_ALLOCATIONS && collections() == 0; i++) {
            sink = new byte[128];
        }
        System.out.println("collections=" + collections());
    }

    private static long collections() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(GarbageCollectorMXBean::getCollectionCount)
                .sum();
    }
}
