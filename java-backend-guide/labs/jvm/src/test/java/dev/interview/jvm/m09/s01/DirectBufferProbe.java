package dev.interview.jvm.m09.s01;

import java.nio.ByteBuffer;

// Run in a child JVM by ExplicitGcTest: allocates and drops 200 direct buffers of 1 MiB each. Their native memory is
// released only after a collection finds the ByteBuffer objects unreachable.
public final class DirectBufferProbe {

    private static final int BUFFERS = 200;
    private static final int ONE_MIB = 1 << 20;

    private DirectBufferProbe() {}

    public static void main(String[] args) {
        try {
            for (int i = 0; i < BUFFERS; i++) {
                ByteBuffer.allocateDirect(ONE_MIB);
            }
            System.out.println("allocated " + BUFFERS + " buffers");
        } catch (OutOfMemoryError e) {
            System.out.println("OutOfMemoryError: " + e.getMessage());
        }
    }
}
