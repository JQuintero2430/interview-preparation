package dev.interview.concurrency.m11.s01;

// Amdahl's and Gustafson's laws as plain functions (M11 §1). p is the fraction of the run time that can run in
// parallel and n the number of processors (threads that really run at the same time). Amdahl measures p on one
// processor; Gustafson measures it on the n-processor run.
public final class Speedup {

    private Speedup() {}

    // Fixed workload: the serial part (1 - p) takes the same time, the parallel part p is divided by n.
    public static double amdahl(double p, int n) {
        requireValid(p, n);
        return 1 / ((1 - p) + p / n);
    }

    // The limit of amdahl(p, n) as n grows: the serial part alone.
    public static double amdahlCeiling(double p) {
        requireValid(p, 1);
        return 1 / (1 - p);
    }

    // Scaled workload: the run time stays fixed and the parallel part grows with n.
    public static double gustafson(double p, int n) {
        requireValid(p, n);
        return (1 - p) + p * n;
    }

    private static void requireValid(double p, int n) {
        if (p < 0 || p > 1) {
            throw new IllegalArgumentException("parallel fraction must be in [0, 1]: " + p);
        }
        if (n < 1) {
            throw new IllegalArgumentException("processors must be at least 1: " + n);
        }
    }
}
