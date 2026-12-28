package dev.interview.concurrency.m13.smoke;

import java.util.concurrent.ForkJoinPool;

// Child-JVM main for M13LabSmokeTest: prints the common pool's parallelism as this JVM sized it.
public final class CommonPoolProbe {

    private CommonPoolProbe() {}

    public static void main(String[] args) {
        System.out.println("parallelism=" + ForkJoinPool.getCommonPoolParallelism());
    }
}
