package dev.interview.jvm.m10.s10;

// The budget method for a container: the limit pays for the whole process, so the heap gets what is left after the
// memory measured outside the heap (NMT's committed total minus the Java heap, taken under peak load) and a headroom
// for what NMT cannot see (native libraries, the C allocator). The result is a -XX:MaxRAMPercentage value, rounded
// down, because that flag sizes the heap as a share of the limit the JVM reads from the container.
public final class HeapBudget {

    private HeapBudget() {}

    public static int maxRamPercentage(long containerLimitBytes, long nonHeapBytes, double headroomFraction) {
        if (containerLimitBytes <= 0 || nonHeapBytes < 0) {
            throw new IllegalArgumentException("limit must be positive and non-heap memory non-negative");
        }
        if (headroomFraction < 0 || headroomFraction >= 1) {
            throw new IllegalArgumentException("headroom must be a fraction in [0, 1): " + headroomFraction);
        }
        long headroomBytes = (long) (containerLimitBytes * headroomFraction);
        long heapBytes = containerLimitBytes - nonHeapBytes - headroomBytes;
        if (heapBytes <= 0) {
            throw new IllegalArgumentException("no room for a heap: non-heap " + nonHeapBytes + " + headroom "
                    + headroomBytes + " >= limit " + containerLimitBytes);
        }
        return (int) (heapBytes * 100 / containerLimitBytes);
    }
}
