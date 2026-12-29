package dev.interview.concurrency.m13.s05;

import java.time.Duration;

// Starting points for pool sizes (M13 §5), as plain arithmetic. A CPU-bound pool gets one thread per processor the
// JVM sees. An I/O-bound pool gets cores × target utilization × (1 + wait ÷ compute), which is Little's Law applied
// to the threads: the cores can finish cores × utilization ÷ compute tasks per second, and each task holds a thread
// for compute + wait. Either result is then capped by the limit of the resource the tasks wait on (a connection
// pool, a partner's concurrency quota), and checked under load: these are starting points, not answers.
public final class PoolSizing {

    private static final double ROUNDING_SLACK = 1e-9;

    private PoolSizing() {}

    // One thread per processor available to this JVM (container-aware; it can change while the JVM runs).
    public static int forCpuBound() {
        return Runtime.getRuntime().availableProcessors();
    }

    public static int forIoBound(int cores, double targetUtilization, Duration waitPerTask, Duration computePerTask) {
        requirePositive(cores, "cores");
        if (!(targetUtilization > 0 && targetUtilization <= 1)) {
            throw new IllegalArgumentException("targetUtilization must be in (0, 1]: " + targetUtilization);
        }
        if (waitPerTask.isNegative() || !computePerTask.isPositive()) {
            throw new IllegalArgumentException(
                    "wait must be >= 0 and compute > 0: " + waitPerTask + ", " + computePerTask);
        }
        double waitToCompute = (double) waitPerTask.toNanos() / computePerTask.toNanos();
        return roundUp(cores * targetUtilization * (1 + waitToCompute));
    }

    // Little's Law: items in the system = arrival rate × time each item spends there.
    public static int fromLittlesLaw(double tasksPerSecond, Duration timePerTask) {
        if (!(tasksPerSecond > 0) || !timePerTask.isPositive()) {
            throw new IllegalArgumentException(
                    "rate and time must be positive: " + tasksPerSecond + ", " + timePerTask);
        }
        return roundUp(tasksPerSecond * timePerTask.toNanos() / 1e9);
    }

    // More threads than the resource they wait on only moves the queue into that resource.
    public static int capToDownstream(int poolSize, int downstreamLimit) {
        requirePositive(poolSize, "poolSize");
        requirePositive(downstreamLimit, "downstreamLimit");
        return Math.min(poolSize, downstreamLimit);
    }

    private static int roundUp(double threads) {
        return Math.max(1, (int) Math.ceil(threads - ROUNDING_SLACK));
    }

    private static void requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " must be at least 1: " + value);
        }
    }
}
