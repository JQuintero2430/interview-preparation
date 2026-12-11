package dev.interview.jvm.m10.s04;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

// The same computation twice: once with its result thrown away, once returned to JMH. The input is a non-final
// field of a @State object, so the JIT cannot fold it into a constant (JMH samples 08 and 10).
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class DeadCodeBenchmark {

    private double x = Math.PI;

    @Benchmark
    public void discarded() {
        Math.log(x); // the result is unused: C2 may remove the call entirely
    }

    @Benchmark
    public double returned() {
        return Math.log(x); // JMH consumes the returned value in a Blackhole
    }
}
