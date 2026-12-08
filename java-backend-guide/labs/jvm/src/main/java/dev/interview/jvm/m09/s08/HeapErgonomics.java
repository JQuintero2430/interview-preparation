package dev.interview.jvm.m09.s08;

// How HotSpot 25 picks the heap size when -Xmx and -Xms are absent (Arguments::set_heap_size), as arithmetic.
// "Available memory" is the container limit when there is one, otherwise physical memory, or -XX:MaxRAM if set.
// The JVM then rounds the result up to its heap alignment, which this model leaves out.
public final class HeapErgonomics {

    private static final long MB = 1024 * 1024;

    // -XX:MaxRAMPercentage, -XX:MinRAMPercentage and -XX:InitialRAMPercentage defaults (java man page, JDK 25).
    public static final double MAX_RAM_PERCENTAGE = 25.0;
    public static final double MIN_RAM_PERCENTAGE = 50.0;
    public static final double INITIAL_RAM_PERCENTAGE = 1.5625;

    // The built-in MaxHeapSize default, "a small heap ... of approximately 125 MB" on a 64-bit JVM.
    public static final long SMALL_HEAP_BYTES = 125 * MB;

    private HeapErgonomics() {}

    public static long defaultMaxHeap(long availableBytes) {
        return defaultMaxHeap(availableBytes, MAX_RAM_PERCENTAGE, MIN_RAM_PERCENTAGE);
    }

    // Small memory: MinRAMPercentage of it. Otherwise MaxRAMPercentage of it, but never less than a small heap.
    public static long defaultMaxHeap(long availableBytes, double maxRamPercentage, double minRamPercentage) {
        long smallMemoryHeap = percentOf(availableBytes, minRamPercentage);
        if (smallMemoryHeap < SMALL_HEAP_BYTES) {
            return smallMemoryHeap;
        }
        return Math.max(percentOf(availableBytes, maxRamPercentage), SMALL_HEAP_BYTES);
    }

    public static long defaultInitialHeap(long availableBytes) {
        return percentOf(availableBytes, INITIAL_RAM_PERCENTAGE);
    }

    private static long percentOf(long bytes, double percentage) {
        return (long) (bytes * percentage / 100);
    }
}
