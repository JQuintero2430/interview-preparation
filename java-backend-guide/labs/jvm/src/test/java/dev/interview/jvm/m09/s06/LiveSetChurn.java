package dev.interview.jvm.m09.s06;

import java.lang.management.ManagementFactory;

// Child-JVM main: keeps a fixed live set of 64 KB arrays (a ring buffer) and replaces its entries as fast as it
// can, so every array becomes garbage after one trip around the ring. Arguments: live set in MB, total allocation
// in MB, and optionally "beans" to print each GarbageCollectorMXBean as "bean|<name>|<count>|<time ms>" at the end.
public final class LiveSetChurn {

    private static final int ARRAY_BYTES = 64 * 1024;
    private static final int ARRAYS_PER_MB = 16;

    private LiveSetChurn() {}

    public static void main(String[] args) {
        int liveMb = Integer.parseInt(args[0]);
        long totalMb = Long.parseLong(args[1]);
        byte[][] live = new byte[liveMb * ARRAYS_PER_MB][];
        long allocated = 0;
        for (long i = 0; i < totalMb * ARRAYS_PER_MB; i++) {
            live[(int) (i % live.length)] = new byte[ARRAY_BYTES];
            allocated += ARRAY_BYTES;
        }
        System.out.println("allocatedMb=" + allocated / (1024 * 1024));
        if (args.length > 2 && args[2].equals("beans")) {
            for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                System.out.println(
                        "bean|" + bean.getName() + "|" + bean.getCollectionCount() + "|" + bean.getCollectionTime());
            }
        }
    }
}
