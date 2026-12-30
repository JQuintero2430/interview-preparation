package dev.interview.concurrency.m13.s07;

import java.util.Objects;
import java.util.concurrent.RecursiveTask;

// Divide-and-conquer sum of a long[] range (M13 §7). At or below the threshold it loops; above it, it splits the range
// in two, forks the left half (pushed on this worker's own deque, where an idle worker may steal it), computes the
// right half on this thread, then joins the left half. The order fork, compute, join keeps this thread busy while the
// other half can run elsewhere; join before compute would leave it waiting.
public final class RangeSum extends RecursiveTask<Long> {

    private final long[] values;
    private final int from;
    private final int to;
    private final int threshold;

    public RangeSum(long[] values, int threshold) {
        this(Objects.requireNonNull(values), 0, values.length, threshold);
    }

    private RangeSum(long[] values, int from, int to, int threshold) {
        if (threshold < 1) {
            throw new IllegalArgumentException("threshold must be at least 1: " + threshold);
        }
        this.values = values;
        this.from = from;
        this.to = to;
        this.threshold = threshold;
    }

    @Override
    protected Long compute() {
        if (to - from <= threshold) {
            return sequentialSum(values, from, to);
        }
        int middle = (from + to) >>> 1;
        RangeSum left = new RangeSum(values, from, middle, threshold);
        RangeSum right = new RangeSum(values, middle, to, threshold);
        left.fork();
        long rightSum = right.compute();
        return left.join() + rightSum;
    }

    public static long sequentialSum(long[] values, int from, int to) {
        long sum = 0;
        for (int i = from; i < to; i++) {
            sum += values[i];
        }
        return sum;
    }
}
