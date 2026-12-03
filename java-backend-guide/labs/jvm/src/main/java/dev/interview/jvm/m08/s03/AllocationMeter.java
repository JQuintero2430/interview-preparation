package dev.interview.jvm.m08.s03;

import java.lang.management.ManagementFactory;

// Measures the heap bytes the current thread allocates per loop iteration, after a warm-up long enough for C2 to
// compile the loop. HotSpot counts TLAB and outside-TLAB allocations in the per-thread total.
public final class AllocationMeter {

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    private AllocationMeter() {}

    public record Measurement(double bytesPerIteration, long checksum) {}

    public static Measurement measure(LoopShape shape, int iterations, int warmUpRounds) {
        long checksum = 0;
        for (int round = 0; round < warmUpRounds; round++) {
            checksum += shape.run(iterations);
        }
        long before = THREADS.getCurrentThreadAllocatedBytes();
        checksum += shape.run(iterations);
        long after = THREADS.getCurrentThreadAllocatedBytes();
        return new Measurement((double) (after - before) / iterations, checksum);
    }
}
