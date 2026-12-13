package dev.interview.jvm.m10.s09;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

// Child main: runs out of one kind of memory, chosen by the first argument, and lets the OutOfMemoryError escape main
// so the JVM prints its ordinary uncaught-exception report. Each mode is sized for the small limits the tests pass
// (-Xmx, -XX:MaxDirectMemorySize, -XX:MaxMetaspaceSize, -XX:CompressedClassSpaceSize). "thread" does not exhaust
// anything: it asks for one thread with a stack far larger than the address space can hold, so the native thread
// cannot be created and the host is not disturbed.
public final class OomProbe {

    private static final List<Object> KEPT = new ArrayList<>();

    private OomProbe() {}

    public static void main(String[] args) throws Exception {
        System.out.println("maxMemory=" + maxMemory());
        switch (args[0]) {
            case "heap" -> fillHeap();
            case "big-request" -> KEPT.add(new byte[(int) Math.min(Integer.MAX_VALUE - 8, 2 * maxMemory())]);
            case "array" -> KEPT.add(new long[Integer.MAX_VALUE]);
            case "array-soft-max" -> KEPT.add(new long[Integer.MAX_VALUE - 8]);
            case "direct" -> fillDirectMemory();
            case "metaspace" -> defineClassesForever();
            case "thread" -> startThreadWithHugeStack();
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static long maxMemory() {
        return Runtime.getRuntime().maxMemory();
    }

    private static void fillHeap() {
        while (true) {
            KEPT.add(new byte[64 * 1024]);
        }
    }

    private static void fillDirectMemory() {
        while (true) {
            KEPT.add(ByteBuffer.allocateDirect(256 * 1024));
        }
    }

    // Each hidden class is a new class with its own metadata, kept alive by its Class object in KEPT.
    private static void defineClassesForever() throws ReflectiveOperationException {
        byte[] bytes = classBytes(MetaspaceTemplate.class);
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        while (true) {
            KEPT.add(lookup.defineHiddenClass(bytes, false).lookupClass());
        }
    }

    private static void startThreadWithHugeStack() throws InterruptedException {
        Thread thread = new Thread(null, () -> {}, "huge-stack", 1L << 50);
        thread.start();
        thread.join();
    }

    private static byte[] classBytes(Class<?> type) {
        try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
