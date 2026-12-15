package dev.interview.jvm.m10.ex1;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

// The two ways of summing order-line amounts that Exercise 10.1 compares. Both return the same int for the same
// amounts, so a benchmark of one against the other compares like with like.
public final class Sums {

    private Sums() {}

    // Every partial sum above 127 is boxed into a new Integer: the Integer cache covers only -128 to 127.
    public static int boxedStream(List<Integer> amounts) {
        return amounts.stream().reduce(0, Integer::sum);
    }

    public static int arrayLoop(int[] amounts) {
        int sum = 0;
        for (int amount : amounts) {
            sum += amount;
        }
        return sum;
    }

    // Amounts 0 to 999, repeating: the same values for the array and for the list built from it.
    public static int[] amounts(int size) {
        return IntStream.range(0, size).map(i -> i % 1_000).toArray();
    }

    public static List<Integer> boxed(int[] amounts) {
        return Arrays.stream(amounts).boxed().toList();
    }
}
