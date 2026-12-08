package dev.interview.jvm.m09.s07;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.List;

// Child JVM main. "gc": a 1 MiB softly reachable array, then up to 5 System.gc() requests; prints after how many
// it was cleared. "oom": a softly reachable 8 MiB array, then strongly held 256 KiB chunks until
// OutOfMemoryError; prints whether the soft reference was cleared by then.
public final class SoftReferenceProbe {

    private static final int CHUNK = 256 * 1024;

    private SoftReferenceProbe() {}

    public static void main(String[] args) {
        if (args[0].equals("gc")) {
            explicitCollections();
        } else {
            untilOutOfMemory();
        }
    }

    private static void explicitCollections() {
        SoftReference<byte[]> soft = new SoftReference<>(new byte[1024 * 1024]);
        for (int i = 1; i <= 5; i++) {
            System.gc();
            if (soft.refersTo(null)) {
                System.out.println("cleared after " + i + " collections");
                return;
            }
        }
        System.out.println("survived 5 collections");
    }

    private static void untilOutOfMemory() {
        SoftReference<byte[]> soft = new SoftReference<>(new byte[8 * 1024 * 1024]);
        List<byte[]> strong = new ArrayList<>();
        try {
            while (true) {
                strong.add(new byte[CHUNK]);
            }
        } catch (OutOfMemoryError e) {
            int chunks = strong.size();
            strong = null; // free the heap before printing
            System.out.println("OutOfMemoryError after " + chunks + " chunks; soft cleared=" + soft.refersTo(null));
        }
    }
}
