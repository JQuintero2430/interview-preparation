package dev.interview.jvm.m09.ex3;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

// The content of a ChunkedOutputStream: its chunks in order and the number of bytes written. Only the last chunk can
// be partly filled.
public final class ChunkedBytes {

    private final List<byte[]> chunks;
    private final long size;

    ChunkedBytes(List<byte[]> chunks, long size) {
        this.chunks = List.copyOf(chunks);
        this.size = size;
    }

    public long size() {
        return size;
    }

    // The length of every array allocated, which is what decides whether G1 sees a humongous object.
    public List<Integer> chunkCapacities() {
        return chunks.stream().map(chunk -> chunk.length).toList();
    }

    public void writeTo(OutputStream out) throws IOException {
        long remaining = size;
        for (byte[] chunk : chunks) {
            int length = (int) Math.min(chunk.length, remaining);
            out.write(chunk, 0, length);
            remaining -= length;
        }
    }
}
