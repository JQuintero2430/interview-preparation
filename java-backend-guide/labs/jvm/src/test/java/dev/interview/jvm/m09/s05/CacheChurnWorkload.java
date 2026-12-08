package dev.interview.jvm.m09.s05;

import java.util.ArrayList;
import java.util.List;

// Child-JVM main: a cache of 1,000-byte entries that is built, then refreshed half at a time, with short-lived
// garbage around every write. The entries outlive several young collections, so they are promoted; each refresh
// leaves the old regions that hold them about half garbage, which is what mixed collections are for.
// Argument: the cache size in MB (1,000 entries per MB).
public final class CacheChurnWorkload {

    private static final int ENTRY_BYTES = 1000;
    private static final int GARBAGE_PER_WRITE = 4;
    private static final int REFRESH_ROUNDS = 6;
    private static volatile Object sink;

    private CacheChurnWorkload() {}

    public static void main(String[] args) {
        int entries = Integer.parseInt(args[0]) * 1000;
        List<byte[]> cache = new ArrayList<>(entries);
        for (int i = 0; i < entries; i++) {
            cache.add(entry());
        }
        for (int round = 0; round < REFRESH_ROUNDS; round++) {
            for (int i = round % 2; i < entries; i += 2) {
                cache.set(i, entry());
            }
        }
        System.out.println("entries=" + cache.size());
    }

    private static byte[] entry() {
        for (int i = 0; i < GARBAGE_PER_WRITE; i++) {
            sink = new byte[ENTRY_BYTES];
        }
        return new byte[ENTRY_BYTES];
    }
}
