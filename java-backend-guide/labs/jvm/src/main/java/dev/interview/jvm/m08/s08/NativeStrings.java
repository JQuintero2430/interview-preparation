package dev.interview.jvm.m08.s08;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

// Calls the C library's strlen through the FFM API: no C glue code, no native method declaration.
// Linker.downcallHandle is a restricted method, so the JVM warns once per module unless native access is enabled
// (the lab's surefire argLine passes --enable-native-access=ALL-UNNAMED).
public final class NativeStrings {

    // size_t strlen(const char *s): a C pointer is an ADDRESS, size_t is 64 bits on the platforms the lab targets.
    private static final MethodHandle STRLEN = Linker.nativeLinker()
            .downcallHandle(
                    Linker.nativeLinker().defaultLookup().find("strlen").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));

    private NativeStrings() {}

    // Copies the string off-heap as a NUL-terminated UTF-8 C string, calls strlen, and frees the copy when the
    // confined arena closes at the end of the try block.
    public static long strlen(String text) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cString = arena.allocateFrom(text);
            return (long) STRLEN.invokeExact(cString);
        }
    }

    public static MethodHandle strlenHandle() {
        return STRLEN;
    }
}
