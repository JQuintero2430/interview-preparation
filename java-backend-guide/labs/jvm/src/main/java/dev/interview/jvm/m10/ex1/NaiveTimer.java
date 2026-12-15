package dev.interview.jvm.m10.ex1;

import java.util.List;
import java.util.Locale;

// The starting code of Exercise 10.1, kept as it was written: one call of each method, each between two
// System.nanoTime() reads, in the JVM that just started. The ratio it prints is the number the exercise teaches
// not to trust.
public final class NaiveTimer {

    static final int DEFAULT_SIZE = 1_000_000;

    private NaiveTimer() {}

    public static void main(String[] args) {
        int size = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_SIZE;
        int[] amounts = Sums.amounts(size);
        List<Integer> boxed = Sums.boxed(amounts);

        long start = System.nanoTime();
        int streamSum = Sums.boxedStream(boxed);
        long streamNanos = System.nanoTime() - start;

        start = System.nanoTime();
        int loopSum = Sums.arrayLoop(amounts);
        long loopNanos = System.nanoTime() - start;

        System.out.println("boxed stream " + streamNanos + " ns, sum " + streamSum);
        System.out.println("array loop " + loopNanos + " ns, sum " + loopSum);
        System.out.printf(Locale.ROOT, "array loop is %.1fx faster%n", (double) streamNanos / loopNanos);
    }
}
