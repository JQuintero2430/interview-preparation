package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a latency histogram as one plain long[] whose elements are updated atomically through an array-element
// VarHandle, instead of one AtomicLong object per bucket (or an AtomicLongArray wrapper around the same array).
public final class BucketCounts {

    private static final VarHandle COUNTS = MethodHandles.arrayElementVarHandle(long[].class);

    private final long[] counts;

    public BucketCounts(int buckets) {
        this.counts = new long[buckets];
    }

    public void increment(int bucket) {
        COUNTS.getAndAdd(counts, bucket, 1L);
    }

    // A volatile read of one element: a plain counts[bucket] would be an ordinary array read with no ordering.
    public long get(int bucket) {
        return (long) COUNTS.getVolatile(counts, bucket);
    }

    public int buckets() {
        return counts.length;
    }
}
