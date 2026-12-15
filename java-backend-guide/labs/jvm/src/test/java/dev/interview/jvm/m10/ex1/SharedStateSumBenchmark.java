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

// Exercise 10.1's alternative approach: the inputs live in a separate @State class that each @Benchmark method
// receives as a parameter, so other benchmark classes could share the same fixture. The class itself holds no state.
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Fork(3)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
public class SharedStateSumBenchmark {

    @State(Scope.Benchmark)
    public static class Amounts {

        @Param({"1000", "100000"})
        private int size;

        private int[] values;
        private List<Integer> boxed;

        @Setup
        public void fill() {
            values = Sums.amounts(size);
            boxed = Sums.boxed(values);
        }
    }

    @Benchmark
    public int boxedStream(Amounts amounts) {
        return Sums.boxedStream(amounts.boxed);
    }

    @Benchmark
    public int arrayLoop(Amounts amounts) {
        return Sums.arrayLoop(amounts.values);
    }
}
