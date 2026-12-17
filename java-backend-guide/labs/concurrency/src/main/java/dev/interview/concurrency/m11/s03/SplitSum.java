package dev.interview.concurrency.m11.s03;

// join() as a hand-off: the worker writes its result to a plain array slot, with no volatile and no lock, and the
// caller reads it only after join() returns. Everything the worker did happens-before join() returns (JLS §17.4.4).
public final class SplitSum {

    private SplitSum() {}

    public static long sum(long[] values) throws InterruptedException {
        int middle = values.length / 2;
        long[] leftResult = new long[1]; // written by the worker, read by the caller after join()
        Thread worker = Thread.ofPlatform().name("sum-left").start(() -> leftResult[0] = sumRange(values, 0, middle));
        long right = sumRange(values, middle, values.length); // the caller works on the other half meanwhile
        worker.join(); // waits for termination; without it, leftResult[0] may still be 0 or not yet visible
        return leftResult[0] + right;
    }

    private static long sumRange(long[] values, int from, int to) {
        long total = 0;
        for (int i = from; i < to; i++) {
            total += values[i];
        }
        return total;
    }
}
