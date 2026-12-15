package dev.interview.jvm.m10.ex1;

import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

// Exercise 10.1's solution: NaiveTimer's comparison as a JMH benchmark. The inputs are non-final fields of this
// @State object, built by a Trial-level @Setup from the @Param size, outside the measured time; each method returns
// its sum, which the generated harness consumes in a Blackhole. The annotations set the run shape for a real
// measurement; runtime options (a test's short run, a command line) override them.
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(3)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class SumBenchmark {

    @Param({"1000", "100000"})
    private int size;

    private int[] amounts;
    private List<Integer> boxedAmounts;

    @Setup
    public void fill() {
        amounts = Sums.amounts(size);
        boxedAmounts = Sums.boxed(amounts);
    }

    @Benchmark
    public int boxedStream() {
        return Sums.boxedStream(boxedAmounts);
    }

    @Benchmark
    public int arrayLoop() {
        return Sums.arrayLoop(amounts);
    }
}
