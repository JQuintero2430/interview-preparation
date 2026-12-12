package dev.interview.jvm.m10.s08;

import java.util.ArrayList;
import java.util.List;

// Child main: keeps every 64 KB block it allocates until the heap is exhausted ("Java heap space"). Run with a small
// -Xmx so the dump that -XX:+HeapDumpOnOutOfMemoryError writes stays small.
public final class HeapFiller {

    private static final List<byte[]> KEPT = new ArrayList<>();

    private HeapFiller() {}

    public static void main(String[] args) {
        while (true) {
            KEPT.add(new byte[64 * 1024]);
        }
    }
}
