package dev.interview.jvm.m08.outputs;

import dev.interview.jvm.m08.s03.Point;
import java.lang.management.ManagementFactory;
import java.util.function.IntToLongFunction;

// Q08.09: escape analysis decides per allocation site, for every path through the compiled code. Each loop creates
// one Point per iteration; they differ only in a branch that publishes the Point. Run in a child JVM with the name of
// a loop as the first argument; prints "bytesPerIteration=<n>" after 50 warm-up rounds of one million iterations.
public final class Q08_09 {

    private static final int ITERATIONS = 1_000_000;
    private static final int WARM_UP_ROUNDS = 50;
    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    // Written by the publishing branches so that the store has an observable effect.
    static volatile Point lastPublished;

    private Q08_09() {}

    // Publishes one Point in 1,024: the branch is taken during warm-up, so C2 compiles it.
    static long escapesOnRareBranch(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            if ((i & 1023) == 0) {
                lastPublished = point;
            }
            total += point.x() + point.y();
        }
        return total;
    }

    // The publishing branch is never taken (i is never negative), so the profile says "never" and C2 leaves it out
    // of the compiled code, with a trap back to the interpreter in its place.
    static long escapesOnBranchNeverTaken(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            if (i < 0) {
                lastPublished = point;
            }
            total += point.x() + point.y();
        }
        return total;
    }

    public static void main(String[] args) {
        IntToLongFunction loop = switch (args[0]) {
            case "rare" -> Q08_09::escapesOnRareBranch;
            case "never" -> Q08_09::escapesOnBranchNeverTaken;
            default -> throw new IllegalArgumentException("unknown loop: " + args[0]);
        };
        long checksum = 0;
        for (int round = 0; round < WARM_UP_ROUNDS; round++) {
            checksum += loop.applyAsLong(ITERATIONS);
        }
        long before = THREADS.getCurrentThreadAllocatedBytes();
        checksum += loop.applyAsLong(ITERATIONS);
        long after = THREADS.getCurrentThreadAllocatedBytes();
        System.out.println("bytesPerIteration=" + (double) (after - before) / ITERATIONS);
        // Printed so the JIT cannot treat the loops' results as unused.
        System.out.println("checksum=" + checksum);
    }
}
