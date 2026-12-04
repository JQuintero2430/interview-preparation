package dev.interview.jvm.m08.s08;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

// A fixed-size array of longs outside the Java heap. The caller's arena decides how long the memory lives and which
// threads may touch it; the segment checks every index against its size and every access against the arena's
// lifetime, so a bad index or a use after close is a Java exception, not a corrupted process.
public final class OffHeapLongs {

    private final MemorySegment segment;

    private OffHeapLongs(MemorySegment segment) {
        this.segment = segment;
    }

    public static OffHeapLongs allocate(Arena arena, long length) {
        return new OffHeapLongs(arena.allocate(ValueLayout.JAVA_LONG, length));
    }

    public long get(long index) {
        return segment.getAtIndex(ValueLayout.JAVA_LONG, index);
    }

    public void set(long index, long value) {
        segment.setAtIndex(ValueLayout.JAVA_LONG, index, value);
    }

    public long length() {
        return segment.byteSize() / ValueLayout.JAVA_LONG.byteSize();
    }

    public long byteSize() {
        return segment.byteSize();
    }

    public boolean isNative() {
        return segment.isNative();
    }
}
