package dev.interview.jvm.m08.s03;

// Three loops that each create one temporary Point per iteration. They differ only in where the Point goes, which is
// exactly what C2's escape analysis looks at.
public enum LoopShape {

    // The Point never leaves the loop body: a candidate for scalar replacement.
    NON_ESCAPING,

    // The Point is published through a static field, so any thread could read it: it escapes globally.
    STORED_IN_STATIC_FIELD,

    // The Point is passed to another method: it stays local only if the JIT inlines that method.
    PASSED_TO_CALLEE;

    // Written by STORED_IN_STATIC_FIELD so the allocation has an observable effect.
    static volatile Point lastPublished;

    public long run(int iterations) {
        return switch (this) {
            case NON_ESCAPING -> nonEscaping(iterations);
            case STORED_IN_STATIC_FIELD -> storedInStaticField(iterations);
            case PASSED_TO_CALLEE -> passedToCallee(iterations);
        };
    }

    private static long nonEscaping(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            total += point.sum();
        }
        return total;
    }

    private static long storedInStaticField(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            lastPublished = point;
            total += point.sum();
        }
        return total;
    }

    private static long passedToCallee(int iterations) {
        long total = 0;
        for (int i = 0; i < iterations; i++) {
            Point point = new Point(i, i + 1L);
            total += sumOf(point);
        }
        return total;
    }

    // Small enough for C2 to inline by default; -XX:CompileCommand=dontinline,...::sumOf prevents it.
    static long sumOf(Point point) {
        return point.sum();
    }
}
