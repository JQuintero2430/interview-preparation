package dev.interview.jvm.m10.smoke;

// Child-JVM main for the M10 smoke test: calls one small method often enough for the JIT to compile it.
public final class HotMethodProbe {

    private static final int CALLS = 2_000_000;

    private HotMethodProbe() {}

    static int work(int x) {
        return x * x + 1;
    }

    public static void main(String[] args) {
        long sum = 0;
        for (int i = 0; i < CALLS; i++) {
            sum += work(i);
        }
        System.out.println("sum " + sum);
    }
}
