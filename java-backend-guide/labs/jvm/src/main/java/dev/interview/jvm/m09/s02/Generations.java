package dev.interview.jvm.m09.s02;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.util.List;
import java.util.Set;

// What a running JVM reports about its generations, read through the standard management beans. The names are
// HotSpot's: each collector registers one bean for young collections, one for full collections, and an old-generation
// memory pool.
public final class Generations {

    private static final Set<String> YOUNG = Set.of("Copy", "PS Scavenge", "G1 Young Generation");
    private static final Set<String> FULL = Set.of("MarkSweepCompact", "PS MarkSweep", "G1 Old Generation");
    private static final Set<String> OLD_POOLS = Set.of("Tenured Gen", "PS Old Gen", "G1 Old Gen");

    private Generations() {}

    public static long youngCollections() {
        return count(YOUNG);
    }

    public static long fullCollections() {
        return count(FULL);
    }

    public static long oldGenerationUsed() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> OLD_POOLS.contains(pool.getName()))
                .map(MemoryPoolMXBean::getUsage)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no old-generation pool: not a generational collector"))
                .getUsed();
    }

    private static long count(Set<String> names) {
        List<GarbageCollectorMXBean> beans = ManagementFactory.getGarbageCollectorMXBeans();
        return beans.stream()
                .filter(bean -> names.contains(bean.getName()))
                .mapToLong(GarbageCollectorMXBean::getCollectionCount)
                .sum();
    }
}
