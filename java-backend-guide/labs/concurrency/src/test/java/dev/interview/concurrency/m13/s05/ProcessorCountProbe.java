package dev.interview.concurrency.m13.s05;

import java.time.Duration;

// Child-JVM main for ProcessorCountTest: prints what this JVM believes about its processors, and the two pool sizes
// that code computing them at start-up would choose (an I/O pool of cores x 1.0 x (1 + 90 ms / 10 ms)).
public final class ProcessorCountProbe {

    private ProcessorCountProbe() {}

    public static void main(String[] args) {
        int processors = Runtime.getRuntime().availableProcessors();
        System.out.println("processors=" + processors);
        System.out.println("cpuPool=" + PoolSizing.forCpuBound());
        System.out.println(
                "ioPool=" + PoolSizing.forIoBound(processors, 1.0, Duration.ofMillis(90), Duration.ofMillis(10)));
    }
}
