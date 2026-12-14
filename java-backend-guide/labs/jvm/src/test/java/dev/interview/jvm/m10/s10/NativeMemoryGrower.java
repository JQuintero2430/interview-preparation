package dev.interview.jvm.m10.s10;

import dev.interview.jvm.m10.support.RunningJvm;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

// Child main for the NMT tests: grows memory outside the Java heap, one of three ways chosen by -Dm10.grow, when a file
// named "grow" appears in its working directory, so the test can take an NMT baseline first. It then prints
// "grown rss_kb_before=<a> rss_kb_after=<b>". Every page is written, so the memory is resident, not only reserved.
//   direct  - 64 direct ByteBuffers of 1 MiB (the JDK's own allocation, which NMT tags)
//   malloc  - 64 blocks of 1 MiB from the C library's malloc, called through the FFM API, as a native library would
//   threads - 200 parked platform threads (one stack each)
public final class NativeMemoryGrower {

    static final int MIB = 1 << 20;
    static final int BLOCKS = 64;
    static final int THREADS = 200;

    private static final int PAGE = 4096;
    private static final long MAX_LIFETIME_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final List<Object> KEEP = new ArrayList<>();
    private static final Map<String, Runnable> MODES = Map.of(
            "direct", NativeMemoryGrower::directBuffers,
            "malloc", NativeMemoryGrower::nativeMalloc,
            "threads", NativeMemoryGrower::parkedThreads);

    private NativeMemoryGrower() {}

    public static void main(String[] args) throws Exception {
        Runnable grow = MODES.get(System.getProperty("m10.grow", "direct"));
        Path trigger = Path.of("grow");
        System.out.println(RunningJvm.READY);
        long deadline = System.nanoTime() + MAX_LIFETIME_NANOS;
        while (System.nanoTime() < deadline) {
            if (Files.deleteIfExists(trigger)) {
                long before = ResidentMemory.kb().orElse(-1);
                grow.run();
                long after = ResidentMemory.kb().orElse(-1);
                System.out.println("grown rss_kb_before=" + before + " rss_kb_after=" + after);
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
        }
    }

    private static void directBuffers() {
        for (int i = 0; i < BLOCKS; i++) {
            ByteBuffer buffer = ByteBuffer.allocateDirect(MIB);
            for (int offset = 0; offset < MIB; offset += PAGE) {
                buffer.put(offset, (byte) 1);
            }
            KEEP.add(buffer);
        }
    }

    private static void nativeMalloc() {
        Linker linker = Linker.nativeLinker();
        MethodHandle malloc = linker.downcallHandle(
                linker.defaultLookup().find("malloc").orElseThrow(),
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_LONG));
        for (int i = 0; i < BLOCKS; i++) {
            MemorySegment block = call(malloc).reinterpret(MIB);
            for (long offset = 0; offset < MIB; offset += PAGE) {
                block.set(ValueLayout.JAVA_BYTE, offset, (byte) 1);
            }
            KEEP.add(block);
        }
    }

    private static MemorySegment call(MethodHandle malloc) {
        try {
            return (MemorySegment) malloc.invokeExact((long) MIB);
        } catch (Throwable e) {
            throw new IllegalStateException("malloc failed", e);
        }
    }

    private static void parkedThreads() {
        for (int i = 0; i < THREADS; i++) {
            KEEP.add(Thread.ofPlatform().daemon().name("parked-" + i).start(LockSupport::park));
        }
    }
}
