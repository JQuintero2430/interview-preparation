package dev.interview.jvm.m08.outputs;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Q08.26 (Difference): the C library's qsort called through the FFM API, with a Java method as its comparator. The
// downcall goes Java → C; the upcall stub lets C call back into Java. No C code is written or compiled.
public final class Q08_26 {

    private static final Linker LINKER = Linker.nativeLinker();

    // void qsort(void *base, size_t count, size_t size, int (*compare)(const void *, const void *))
    private static final MethodHandle QSORT = LINKER.downcallHandle(
            LINKER.defaultLookup().find("qsort").orElseThrow(),
            FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS));

    // int compare(const int *a, const int *b): the target layout makes each pointer a 4-byte segment Java can read.
    private static final FunctionDescriptor COMPARE_DESCRIPTOR =
            FunctionDescriptor.of(JAVA_INT, ADDRESS.withTargetLayout(JAVA_INT), ADDRESS.withTargetLayout(JAVA_INT));

    private static final MethodHandle COMPARE = compareHandle();

    private Q08_26() {}

    public static int[] sort(int[] values) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment array = arena.allocateFrom(JAVA_INT, values);
            MemorySegment comparator = LINKER.upcallStub(COMPARE, COMPARE_DESCRIPTOR, arena);
            QSORT.invokeExact(array, (long) values.length, JAVA_INT.byteSize(), comparator);
            return array.toArray(JAVA_INT);
        }
    }

    static int compare(MemorySegment left, MemorySegment right) {
        return Integer.compare(left.get(JAVA_INT, 0), right.get(JAVA_INT, 0));
    }

    private static MethodHandle compareHandle() {
        try {
            return MethodHandles.lookup()
                    .findStatic(
                            Q08_26.class,
                            "compare",
                            MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
