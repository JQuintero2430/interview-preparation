package dev.interview.jvm.m10.smoke;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

// The smallest JMH benchmark: returning the result hands it to JMH, so the JIT cannot discard the work.
@State(Scope.Thread)
public class SmokeBenchmark {

    private int x = 42;

    @Benchmark
    public int square() {
        return x * x;
    }
}
