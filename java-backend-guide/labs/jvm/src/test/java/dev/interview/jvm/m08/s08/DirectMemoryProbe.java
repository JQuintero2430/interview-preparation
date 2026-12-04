package dev.interview.jvm.m08.s08;

import java.lang.foreign.Arena;
import java.nio.ByteBuffer;

// Child-JVM main for DirectMemoryTest, run with a small -XX:MaxDirectMemorySize: two direct buffers that together
// exceed it, then an FFM allocation larger than the whole limit.
public final class DirectMemoryProbe {

    static final int BUFFER_BYTES = 600_000;
    static final long ARENA_BYTES = 2_000_000;

    private DirectMemoryProbe() {}

    public static void main(String[] args) {
        ByteBuffer first = ByteBuffer.allocateDirect(BUFFER_BYTES);
        System.out.println("first direct buffer: " + first.capacity());
        try {
            ByteBuffer.allocateDirect(BUFFER_BYTES);
        } catch (OutOfMemoryError e) {
            System.out.println(e);
        }
        try (Arena arena = Arena.ofConfined()) {
            System.out.println("arena segment: " + arena.allocate(ARENA_BYTES).byteSize());
        }
    }
}
