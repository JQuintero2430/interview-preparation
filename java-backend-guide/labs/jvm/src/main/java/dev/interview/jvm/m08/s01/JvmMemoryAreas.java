package dev.interview.jvm.m08.s01;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.util.List;
import java.util.stream.Stream;

// Lists every memory area the running JVM can name about itself: the heap pools, the non-heap pools (Metaspace,
// the compressed class space, the code cache segments) and the NIO buffer pools. A dashboard built on heap metrics
// alone sees only the first group.
public final class JvmMemoryAreas {

    public enum Kind {
        HEAP,
        NON_HEAP,
        BUFFER_POOL
    }

    // maxBytes is -1 when the JVM reports no limit for the area.
    public record Area(String name, Kind kind, long usedBytes, long maxBytes) {}

    private JvmMemoryAreas() {}

    public static List<Area> snapshot() {
        Stream<Area> pools = ManagementFactory.getMemoryPoolMXBeans().stream().map(JvmMemoryAreas::fromPool);
        Stream<Area> buffers = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .map(JvmMemoryAreas::fromBufferPool);
        return Stream.concat(pools, buffers).toList();
    }

    public static List<Area> ofKind(List<Area> areas, Kind kind) {
        return areas.stream().filter(area -> area.kind() == kind).toList();
    }

    private static Area fromPool(MemoryPoolMXBean pool) {
        Kind kind = pool.getType() == MemoryType.HEAP ? Kind.HEAP : Kind.NON_HEAP;
        return new Area(
                pool.getName(), kind, pool.getUsage().getUsed(), pool.getUsage().getMax());
    }

    // A buffer pool reports what it uses, not a maximum: direct buffers are bounded by -XX:MaxDirectMemorySize.
    private static Area fromBufferPool(BufferPoolMXBean pool) {
        return new Area(pool.getName(), Kind.BUFFER_POOL, pool.getMemoryUsed(), -1);
    }
}
