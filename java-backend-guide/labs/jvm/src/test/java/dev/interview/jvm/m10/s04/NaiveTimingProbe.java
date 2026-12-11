package dev.interview.jvm.m10.s04;

// Child main for §4: the timing loop people write before they know JMH. It times the same call in every round with
// System.nanoTime() and prints one line per round, so the test can show how far apart the rounds are.
public final class NaiveTimingProbe {

    static final int ROUNDS = 12;
    private static final int SIZE = 200_000;

    private NaiveTimingProbe() {}

    public static void main(String[] args) {
        int[] data = new int[SIZE];
        for (int i = 0; i < SIZE; i++) {
            data[i] = i % 1_000;
        }
        long sink = 0;
        for (int round = 1; round <= ROUNDS; round++) {
            long start = System.nanoTime();
            sink += checksum(data);
            long elapsed = System.nanoTime() - start;
            System.out.println("round " + round + " " + elapsed);
        }
        System.out.println("sink " + sink); // uses the results, so the JIT cannot drop the calls
    }

    static long checksum(int[] data) {
        long sum = 0;
        for (int value : data) {
            sum = sum * 31 + value;
        }
        return sum;
    }
}
