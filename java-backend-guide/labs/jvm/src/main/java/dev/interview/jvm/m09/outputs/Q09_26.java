package dev.interview.jvm.m09.outputs;

import dev.interview.jvm.m09.s02.Generations;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Set;

// Q09.26 (and Q09.24): request traffic with a fixed amount of work per request. Each request keeps 8 KiB of data
// until it completes and allocates 32 KiB of temporary garbage. "In flight" is how many requests are open at once,
// so by Little's law ten times the traffic at the same latency is ten times the requests in flight. Arguments: requests
// in flight, total requests. Prints the collection counts and the accumulated collection times of the young and full
// collectors, for example "young=59 full=2 young ms=166 full ms=26".
public final class Q09_26 {

    static final int CHUNK_BYTES = 2048;
    static final int KEPT_CHUNKS = 4;
    static final int TEMPORARY_CHUNKS = 16;
    private static final Set<String> YOUNG = Set.of("Copy", "PS Scavenge", "G1 Young Generation");
    private static final Set<String> FULL = Set.of("MarkSweepCompact", "PS MarkSweep", "G1 Old Generation");

    private static volatile Object sink;

    private Q09_26() {}

    public static void main(String[] args) {
        serve(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
        System.out.println("young=" + Generations.youngCollections() + " full=" + Generations.fullCollections()
                + " young ms=" + millis(YOUNG) + " full ms=" + millis(FULL));
    }

    // A request's data stays reachable until the request inFlight places later replaces it in the ring.
    static void serve(int inFlight, int requests) {
        byte[][][] open = new byte[inFlight][][];
        for (int request = 0; request < requests; request++) {
            open[request % inFlight] = handle();
        }
        sink = open;
    }

    private static byte[][] handle() {
        byte[][] kept = new byte[KEPT_CHUNKS][];
        for (int i = 0; i < KEPT_CHUNKS; i++) {
            kept[i] = new byte[CHUNK_BYTES];
        }
        for (int i = 0; i < TEMPORARY_CHUNKS; i++) {
            sink = new byte[CHUNK_BYTES];
        }
        return kept;
    }

    private static long millis(Set<String> collectors) {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .filter(bean -> collectors.contains(bean.getName()))
                .mapToLong(GarbageCollectorMXBean::getCollectionTime)
                .sum();
    }
}
