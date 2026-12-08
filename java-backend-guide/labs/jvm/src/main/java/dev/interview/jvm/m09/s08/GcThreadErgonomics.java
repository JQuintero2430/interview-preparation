package dev.interview.jvm.m09.s08;

// How many GC threads HotSpot 25 starts when -XX:ParallelGCThreads and -XX:ConcGCThreads are absent
// (WorkerPolicy::calc_parallel_worker_threads and G1Arguments), from the processor count the JVM sees:
// the container's CPU limit, or -XX:ActiveProcessorCount.
public final class GcThreadErgonomics {

    private static final int SWITCH_POINT = 8;

    private GcThreadErgonomics() {}

    // All processors up to 8, then five eighths of each processor beyond 8 (x86-64 and AArch64 Linux).
    public static int parallelGcThreads(int processors) {
        if (processors <= SWITCH_POINT) {
            return processors;
        }
        return SWITCH_POINT + (processors - SWITCH_POINT) * 5 / 8;
    }

    // G1's concurrent marking threads: about a quarter of the parallel threads, at least one.
    public static int g1ConcGcThreads(int parallelGcThreads) {
        return Math.max((parallelGcThreads + 2) / 4, 1);
    }
}
