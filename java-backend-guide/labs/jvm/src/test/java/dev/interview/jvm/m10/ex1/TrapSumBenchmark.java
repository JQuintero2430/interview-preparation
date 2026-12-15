package dev.interview.jvm.m10.ex1;

import java.util.List;
import org.openjdk.jmh.annotations.Benchmark;

// The first attempt at Exercise 10.1, kept as a fixture: NaiveTimer's code moved into @Benchmark methods with its
// habits intact. The JMH annotation processor accepts it, which is the point: every trap here compiles and runs.
// BenchmarkRule reports each one. Never run it for a number.
public class TrapSumBenchmark {

    private static final int[] AMOUNTS = Sums.amounts(1_000);
    private static final List<Integer> BOXED = Sums.boxed(AMOUNTS);

    @Benchmark
    public void boxedStream() {
        Sums.boxedStream(BOXED); // the sum is dropped, so the JIT may drop the work
    }

    @Benchmark
    public void arrayLoop() {
        Sums.arrayLoop(AMOUNTS); // a static final input the JIT can treat as a constant
    }
}
