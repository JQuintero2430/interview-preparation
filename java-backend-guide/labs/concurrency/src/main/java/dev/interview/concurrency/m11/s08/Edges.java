package dev.interview.concurrency.m11.s08;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

// Plain arrays moved between threads by the happens-before edges of Thread.start, Thread.join, and an executor's
// submit and Future.get (M11 §8). No field or array here is volatile and no code locks: each read sees the write it
// needs only because a JLS rule (§17.4.5) or a java.util.concurrent guarantee orders the write before it.
public final class Edges {

    private Edges() {}

    // start edge: the caller wrote input before start(), so the new thread sees every element.
    // join edge: the new thread wrote result[0] before it ended, so the caller sees it once join() returns.
    public static long sumOnNewThread(int[] input) throws InterruptedException {
        long[] result = new long[1];
        Thread worker = Thread.ofPlatform().name("m11-s08-sum").start(() -> result[0] = sum(input));
        worker.join();
        return result[0];
    }

    // join edge alone: the array is created and filled by the new thread; the caller reads even the reference to it
    // only after join() returns.
    public static int[] filledOnNewThread(int length) throws InterruptedException {
        int[][] holder = new int[1][];
        Thread worker = Thread.ofPlatform().name("m11-s08-fill").start(() -> holder[0] = countingUpTo(length));
        worker.join();
        return holder[0];
    }

    // submit edge: input was written before submit(), so the task sees it. Future.get edge: everything the task did
    // happens-before get() returns, so the caller sees output although the task returns nothing.
    public static int[] doubledOnPool(ExecutorService pool, int[] input)
            throws InterruptedException, ExecutionException {
        int[] output = new int[input.length];
        Future<?> done = pool.submit(() -> {
            for (int i = 0; i < input.length; i++) {
                output[i] = input[i] * 2;
            }
        });
        done.get();
        return output;
    }

    private static long sum(int[] values) {
        long total = 0;
        for (int value : values) {
            total += value;
        }
        return total;
    }

    private static int[] countingUpTo(int length) {
        int[] values = new int[length];
        for (int i = 0; i < length; i++) {
            values[i] = i + 1;
        }
        return values;
    }
}
