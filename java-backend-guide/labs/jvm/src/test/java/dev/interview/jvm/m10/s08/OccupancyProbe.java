package dev.interview.jvm.m10.s08;

import java.util.ArrayDeque;
import java.util.Deque;

// Child main: ROUNDS rounds of "traffic", each allocating 1 MB of 1 KB sessions. "leak" keeps every session; "steady"
// keeps only the last round's (a bounded working set). After each round it asks for a collection and prints
// "round <n> <old generation bytes in use after the last collection>". Run with -XX:+UseSerialGC, where System.gc()
// is a full collection of both generations.
public final class OccupancyProbe {

    static final int ROUNDS = 10;
    private static final int SESSIONS_PER_ROUND = 1024;

    private static final Deque<byte[]> SESSIONS = new ArrayDeque<>();

    private OccupancyProbe() {}

    public static void main(String[] args) {
        boolean leak = args[0].equals("leak");
        for (int round = 1; round <= ROUNDS; round++) {
            for (int i = 0; i < SESSIONS_PER_ROUND; i++) {
                SESSIONS.addLast(new byte[1024]);
                if (!leak && SESSIONS.size() > SESSIONS_PER_ROUND) {
                    SESSIONS.removeFirst();
                }
            }
            System.gc();
            System.out.println("round " + round + " "
                    + PostGcOccupancy.oldGenUsedAfterLastCollection().orElseThrow());
        }
    }
}
