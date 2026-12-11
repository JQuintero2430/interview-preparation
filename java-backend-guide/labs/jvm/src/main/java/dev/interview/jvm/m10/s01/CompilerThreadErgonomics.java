package dev.interview.jvm.m10.s01;

// How many JIT compiler threads HotSpot 25 allows when -XX:CICompilerCount is absent
// (CompilationPolicy::initialize, 64-bit, tiered): log2(n) * log2(log2(n)) * 3 / 2 for n processors, at least 2,
// one third of them for C1 and the rest for C2. HotSpot lowers the count further only when the compiler buffers
// would not fit in the code cache, which the default 240 MiB never triggers.
public final class CompilerThreadErgonomics {

    private static final int MINIMUM_WITH_BOTH_COMPILERS = 2;

    private CompilerThreadErgonomics() {}

    public static int compilerThreads(int processors) {
        int logCpu = log2(processors);
        int logLogCpu = log2(Math.max(logCpu, 1));
        return Math.max(logCpu * logLogCpu * 3 / 2, MINIMUM_WITH_BOTH_COMPILERS);
    }

    public static int c1Threads(int processors) {
        return Math.max(compilerThreads(processors) / 3, 1);
    }

    public static int c2Threads(int processors) {
        return Math.max(compilerThreads(processors) - c1Threads(processors), 1);
    }

    private static int log2(int value) {
        return 31 - Integer.numberOfLeadingZeros(value);
    }
}
