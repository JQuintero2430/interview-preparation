package dev.interview.jvm.m10.s08;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Objects;
import java.util.OptionalLong;

// The leak signal: how much of the old generation was still in use right after the last collection of that pool.
// MemoryPoolMXBean.getCollectionUsage() is that number (getUsage() is the current fill level, garbage included, which
// rises and falls with every allocation burst). Old-generation pool names depend on the collector: "Tenured Gen"
// (Serial), "PS Old Gen" (Parallel), "G1 Old Gen" (G1), "ZGC Old Generation" (ZGC).
public final class PostGcOccupancy {

    private PostGcOccupancy() {}

    public static OptionalLong oldGenUsedAfterLastCollection() {
        return ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP)
                .filter(PostGcOccupancy::isOldGeneration)
                .map(MemoryPoolMXBean::getCollectionUsage)
                .filter(Objects::nonNull)
                .mapToLong(MemoryUsage::getUsed)
                .findFirst();
    }

    private static boolean isOldGeneration(MemoryPoolMXBean pool) {
        String name = pool.getName();
        return name.contains("Old") || name.contains("Tenured");
    }
}
