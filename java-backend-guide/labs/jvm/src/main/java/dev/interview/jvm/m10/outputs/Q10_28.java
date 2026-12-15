package dev.interview.jvm.m10.outputs;

import java.util.ArrayList;
import java.util.List;

// Q10.28: what java.lang.Runtime reports about the JVM's resources, before and after the program keeps 40 MB.
// maxMemory() is the most the heap may grow to, totalMemory() the heap committed now, freeMemory() the unused part of
// that committed heap; availableProcessors() is the CPU count the JVM derived (from the container when there is one).
// None of the three memory numbers covers the memory outside the heap.
public final class Q10_28 {

    private static final int BLOCK = 256 * 1024;
    private static final int BLOCKS = 160;
    private static final List<byte[]> KEPT = new ArrayList<>();

    private Q10_28() {}

    public static void main(String[] args) {
        Runtime runtime = Runtime.getRuntime();
        System.out.println("processors=" + runtime.availableProcessors());
        print("start", runtime);
        for (int i = 0; i < BLOCKS; i++) {
            KEPT.add(new byte[BLOCK]);
        }
        print("kept " + KEPT.size() * BLOCK / (1024 * 1024) + " MiB", runtime);
    }

    private static void print(String moment, Runtime runtime) {
        System.out.println(moment + ": max=" + runtime.maxMemory() + " total=" + runtime.totalMemory() + " free="
                + runtime.freeMemory());
    }
}
