package dev.interview.jvm.m08.ex2;

import java.lang.management.ManagementFactory;
import java.util.function.IntToLongFunction;

// Run in a child JVM: prints "bytesPerIteration=<n>" for the loop named by the first argument, measured with
// getCurrentThreadAllocatedBytes after 50 warm-up rounds of one million iterations (the s03 AllocationMeter method),
// then "checksum=<n>" so the JIT cannot discard the loops.
public final class EntryAllocationProbe {

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    private static final int ITERATIONS = 1_000_000;
    private static final int WARM_UP_ROUNDS = 50;
    private static final int CACHE_SLOTS = 1_024;

    private static final CompactPriceEntry CACHED = CompactPriceEntry.from(FootprintProbe.sample());
    private static final PriceEntry SOURCE = FootprintProbe.sample();
    private static final CompactPriceEntry[] CACHE = new CompactPriceEntry[CACHE_SLOTS];

    private EntryAllocationProbe() {}

    // Reads the hour through the accessor, which builds a LocalDateTime (and its LocalDate and LocalTime) per call.
    static long readTimestamp(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            total += CACHED.timestamp().getHour();
        }
        return total;
    }

    // Converts and stores entries, as a cache refresh does: the stored objects outlive the loop.
    static long storeInCache(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            CompactPriceEntry entry = CompactPriceEntry.from(SOURCE);
            CACHE[i & (CACHE_SLOTS - 1)] = entry;
            total += entry.priceMinor();
        }
        return total;
    }

    public static void main(String[] args) {
        IntToLongFunction loop = "STORE_IN_CACHE".equals(args[0])
                ? EntryAllocationProbe::storeInCache
                : EntryAllocationProbe::readTimestamp;
        long checksum = 0;
        for (int round = 0; round < WARM_UP_ROUNDS; round++) {
            checksum += loop.applyAsLong(ITERATIONS);
        }
        long before = THREADS.getCurrentThreadAllocatedBytes();
        checksum += loop.applyAsLong(ITERATIONS);
        long after = THREADS.getCurrentThreadAllocatedBytes();
        System.out.println("bytesPerIteration=" + (double) (after - before) / ITERATIONS);
        System.out.println("checksum=" + checksum);
    }
}
