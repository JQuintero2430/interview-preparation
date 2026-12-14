package dev.interview.jvm.m10.s10;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;

// Child main: what the JVM decided about CPUs, and what follows from it. Run with -XX:ActiveProcessorCount=n, which
// stands in for a container's CPU limit. Prints the processor count, the common pool's parallelism, and the thread
// that ran a CompletableFuture.supplyAsync task with no executor given; then Runtime.maxMemory(), for comparison with
// the process's real footprint.
public final class ProcessorsProbe {

    private ProcessorsProbe() {}

    public static void main(String[] args) {
        System.out.println("processors=" + Runtime.getRuntime().availableProcessors());
        System.out.println("common_parallelism=" + ForkJoinPool.getCommonPoolParallelism());
        String asyncThread = CompletableFuture.supplyAsync(
                        () -> Thread.currentThread().getName())
                .join();
        System.out.println("async_thread=" + asyncThread);
        System.out.println("max_memory=" + Runtime.getRuntime().maxMemory());
    }
}
