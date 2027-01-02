package dev.interview.concurrency.m13.ex3;

import java.nio.ByteBuffer;

// One piece of the file (Ex13.3): its position in the file and its bytes. The record keeps a read-only buffer and
// hands out duplicates, so no reader can move the position that equals and hashCode depend on (ByteBuffer equality
// compares the remaining bytes, which is what two chunks with the same content should mean).
public record Chunk(long index, ByteBuffer data) {

    public Chunk {
        if (index < 0) {
            throw new IllegalArgumentException("index must not be negative: " + index);
        }
        data = data.asReadOnlyBuffer();
    }

    @Override
    public ByteBuffer data() {
        return data.duplicate();
    }
}
