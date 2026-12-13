package dev.interview.jvm.m10.s09;

import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;

// The direct-buffer pool as the JVM reports it: how many buffers, how many bytes they hold. "Direct buffer memory"
// errors happen when this pool reaches its limit (-XX:MaxDirectMemorySize, or the maximum heap size when the flag is
// not set), so this is the number to plot and alert on before the error, not after.
public final class DirectMemoryGauge {

    private static final String DIRECT_POOL = "direct";

    private DirectMemoryGauge() {}

    public record Reading(long count, long memoryUsed, long totalCapacity) {}

    public static Reading read() {
        return ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> DIRECT_POOL.equals(pool.getName()))
                .findFirst()
                .map(pool -> new Reading(pool.getCount(), pool.getMemoryUsed(), pool.getTotalCapacity()))
                .orElseThrow(() -> new IllegalStateException("no direct buffer pool"));
    }
}
