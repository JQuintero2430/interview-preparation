package dev.interview.jvm.m10.s01;

// Child-JVM main for §1: "calls" calls a small method two million times (it gets hot through its invocation
// counter); "loop" runs one long loop inside a single call (it gets hot through its back-edge counter, so only
// on-stack replacement can move the running call into compiled code).
public final class TieredProbe {

    private static final int CALLS = 2_000_000;
    private static final int LOOP_ITERATIONS = 100_000_000;

    private TieredProbe() {}

    static int square(int x) {
        return x * x + 1;
    }

    static long mixLoop(int iterations) {
        long state = 0;
        for (int i = 0; i < iterations; i++) {
            state += i ^ (state >>> 3);
        }
        return state;
    }

    public static void main(String[] args) {
        if (args[0].equals("calls")) {
            long sum = 0;
            for (int i = 0; i < CALLS; i++) {
                sum += square(i);
            }
            System.out.println("result " + sum);
        } else {
            System.out.println("result " + mixLoop(LOOP_ITERATIONS));
        }
    }
}
