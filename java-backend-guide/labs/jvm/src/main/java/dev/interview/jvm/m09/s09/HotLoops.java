package dev.interview.jvm.m09.s09;

// The kind of loop that can hold up a safepoint: an int index, a constant stride and a bound fixed before the loop
// starts (a "counted loop" to C2). With no safepoint poll on its back edge, a thread running it cannot stop until the
// loop ends.
public final class HotLoops {

    private HotLoops() {}

    // A dependent multiply-add chain, so the JIT cannot fold the loop away or replace it with a formula.
    public static long mix(int iterations) {
        long state = 1;
        for (int i = 0; i < iterations; i++) {
            state = state * 31 + i;
        }
        return state;
    }
}
