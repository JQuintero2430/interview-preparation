package dev.interview.jvm.m09.s02;

import java.util.ArrayList;
import java.util.List;

// A workload of known shape: a retained set that stays reachable for the whole run, plus a stream of short-lived
// arrays that die as soon as the next one replaces them. Run it in a child JVM with a fixed heap and collector.
public final class GenerationalWorkload {

    public static final int RETAINED_CHUNK_BYTES = 1_000;
    private static final int GARBAGE_BYTES = 112;
    private static final int GARBAGE_PER_STEP = 512;
    private static final long MAX_STEPS = 200_000L;

    private static volatile Object sink;

    private GenerationalWorkload() {}

    public static List<byte[]> retain(int kibibytes) {
        List<byte[]> retained = new ArrayList<>(kibibytes);
        for (int i = 0; i < kibibytes; i++) {
            retained.add(new byte[RETAINED_CHUNK_BYTES]);
        }
        return retained;
    }

    // Allocates garbage until the JVM has run the given number of collections of any kind (or a safety bound).
    public static void churnUntilCollections(int collections) {
        long target = totalCollections() + collections;
        for (long step = 0; step < MAX_STEPS && totalCollections() < target; step++) {
            for (int i = 0; i < GARBAGE_PER_STEP; i++) {
                sink = new byte[GARBAGE_BYTES];
            }
        }
    }

    private static long totalCollections() {
        return Generations.youngCollections() + Generations.fullCollections();
    }
}
