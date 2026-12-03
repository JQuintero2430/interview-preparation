package dev.interview.jvm.m08.s03;

// Run in a child JVM: prints "bytesPerIteration=<n>" for the LoopShape named by the first argument, measured after
// 50 warm-up rounds of one million iterations each.
public final class AllocationProbe {

    private static final int ITERATIONS = 1_000_000;
    private static final int WARM_UP_ROUNDS = 50;

    private AllocationProbe() {}

    public static void main(String[] args) {
        AllocationMeter.Measurement measurement =
                AllocationMeter.measure(LoopShape.valueOf(args[0]), ITERATIONS, WARM_UP_ROUNDS);
        // The checksum is printed so the JIT cannot treat the loops' results as unused.
        System.out.println("bytesPerIteration=" + measurement.bytesPerIteration());
        System.out.println("checksum=" + measurement.checksum());
    }
}
