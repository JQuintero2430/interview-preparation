package dev.interview.jvm.m10.outputs;

import java.lang.management.ClassLoadingMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;

// Q10.09: the hand-written "benchmark" under review, and the evidence of what it measured. Mode "review" runs the code
// as written: one timed call of the old stream version, then one of the new loop. Mode "evidence" times each version
// twice, in the same order, and prints how many classes the JVM loaded during each timed call.
public final class Q10_09 {

    private static final int LINES = 10_000;

    private Q10_09() {}

    // The old version.
    static long sumWithStream(List<Integer> amounts) {
        return amounts.stream().mapToLong(Integer::longValue).sum();
    }

    // The "40x faster" rewrite.
    static long sumWithLoop(List<Integer> amounts) {
        long total = 0;
        for (int i = 0; i < amounts.size(); i++) {
            total += amounts.get(i);
        }
        return total;
    }

    // The code under review.
    static void review(List<Integer> amounts) {
        long start = System.nanoTime();
        long oldTotal = sumWithStream(amounts);
        long oldNanos = System.nanoTime() - start;

        start = System.nanoTime();
        sumWithLoop(amounts);
        long newNanos = System.nanoTime() - start;

        System.out.println("old total " + oldTotal + " in " + oldNanos + " ns");
        System.out.println("new in " + newNanos + " ns");
        System.out.println("speed-up " + oldNanos / newNanos + "x");
    }

    // The same calls, each version twice, with the classes loaded during each timed call.
    static void evidence(List<Integer> amounts) {
        ClassLoadingMXBean classes = ManagementFactory.getClassLoadingMXBean();
        classes.getTotalLoadedClassCount(); // load the bean's own classes before any timing
        measure("stream#1", classes, () -> sumWithStream(amounts));
        measure("stream#2", classes, () -> sumWithStream(amounts));
        measure("loop#1", classes, () -> sumWithLoop(amounts));
        measure("loop#2", classes, () -> sumWithLoop(amounts));
    }

    private static void measure(String label, ClassLoadingMXBean classes, LongSupplier call) {
        long loadedBefore = classes.getTotalLoadedClassCount();
        long start = System.nanoTime();
        long total = call.getAsLong();
        long nanos = System.nanoTime() - start;
        long loaded = classes.getTotalLoadedClassCount() - loadedBefore;
        System.out.println(label + " total=" + total + " nanos=" + nanos + " classes=" + loaded);
    }

    public static void main(String[] args) {
        List<Integer> amounts = new ArrayList<>(LINES);
        for (int i = 0; i < LINES; i++) {
            amounts.add(i % 500);
        }
        if (args.length > 0 && args[0].equals("evidence")) {
            evidence(amounts);
        } else {
            review(amounts);
        }
    }
}
