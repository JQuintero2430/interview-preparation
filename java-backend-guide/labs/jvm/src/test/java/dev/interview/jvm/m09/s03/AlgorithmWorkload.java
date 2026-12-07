package dev.interview.jvm.m09.s03;

import java.util.ArrayList;
import java.util.List;

// Child-JVM main for AlgorithmLogsTest: keeps 8 MB live, replaces part of it while allocating short-lived
// arrays (young collections, some promotion, old-to-young stores), then requests one collection of the whole heap.
public final class AlgorithmWorkload {

    private static final int RETAINED = 8_000;
    private static volatile Object sink;

    private AlgorithmWorkload() {}

    public static void main(String[] args) {
        List<byte[]> retained = new ArrayList<>(RETAINED);
        for (int i = 0; i < RETAINED; i++) {
            retained.add(new byte[1_000]);
        }
        for (int i = 0; i < 3_000_000; i++) {
            sink = new byte[112];
            if (i % 4 == 0) {
                retained.set(i % RETAINED, new byte[1_000]);
            }
        }
        System.gc();
        System.out.println("retained=" + retained.size());
    }
}
