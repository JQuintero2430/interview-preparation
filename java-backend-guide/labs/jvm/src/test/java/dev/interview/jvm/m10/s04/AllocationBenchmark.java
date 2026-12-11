package dev.interview.jvm.m10.s04;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

// Two ways to sum the same numbers. The inputs are built once per trial in @Setup, outside the measurement, so the
// allocation -prof gc reports per operation belongs to the summing alone.
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class AllocationBenchmark {

    @Param({"1000"})
    private int size;

    private int[] array;
    private List<Integer> boxed;

    @Setup
    public void fill() {
        array = IntStream.range(0, size).toArray();
        boxed = IntStream.range(0, size).boxed().toList();
    }

    @Benchmark
    public long primitiveLoop() {
        long sum = 0;
        for (int value : array) {
            sum += value;
        }
        return sum;
    }

    @Benchmark
    public Integer boxedStream() {
        return boxed.stream().reduce(0, Integer::sum); // each partial sum above 127 is a new Integer
    }
}
