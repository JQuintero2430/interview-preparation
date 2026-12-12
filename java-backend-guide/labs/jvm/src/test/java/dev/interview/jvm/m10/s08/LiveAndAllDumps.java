package dev.interview.jvm.m10.s08;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

// Child main: keeps 4 MB reachable, allocates 16 MB that becomes garbage at once, then dumps the heap twice with
// HeapDumps: live=false first (no collection, the garbage is still there), then live=true (full collection first).
// Prints "all <bytes>" and "live <bytes>". Run with Serial and a young generation big enough that the garbage never
// triggers a collection before the first dump.
public final class LiveAndAllDumps {

    private static final List<byte[]> RETAINED = new ArrayList<>();

    private LiveAndAllDumps() {}

    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        for (int i = 0; i < 64; i++) {
            RETAINED.add(new byte[64 * 1024]);
        }
        List<byte[]> garbage = new ArrayList<>();
        for (int i = 0; i < 256; i++) {
            garbage.add(new byte[64 * 1024]);
        }
        System.out.println("garbage blocks " + garbage.size());
        garbage = null;
        Path all = HeapDumps.dump(directory, "all", false);
        Path live = HeapDumps.dump(directory, "live", true);
        System.out.println("all " + Files.size(all));
        System.out.println("live " + Files.size(live));
    }
}
