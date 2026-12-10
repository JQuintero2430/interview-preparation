package dev.interview.jvm.m09.ex3;

import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

// An in-memory OutputStream that never copies and never allocates an array longer than the sizing's maximum: when a
// chunk is full it starts a new one, twice as long as the last, up to the maximum.
public final class ChunkedOutputStream extends OutputStream {

    private final ChunkSizing sizing;
    private final List<byte[]> chunks = new ArrayList<>();
    private byte[] current;
    private int position;
    private long size;

    public ChunkedOutputStream(ChunkSizing sizing) {
        this.sizing = sizing;
        this.current = new byte[sizing.firstChunkLength()];
        chunks.add(current);
    }

    @Override
    public void write(int b) {
        ensureRoom();
        current[position++] = (byte) b;
        size++;
    }

    @Override
    public void write(byte[] bytes, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, bytes.length);
        int copied = 0;
        while (copied < length) {
            ensureRoom();
            int step = Math.min(length - copied, current.length - position);
            System.arraycopy(bytes, offset + copied, current, position, step);
            position += step;
            copied += step;
        }
        size += length;
    }

    // A snapshot of what was written so far; write nothing more after taking it.
    public ChunkedBytes toChunkedBytes() {
        return new ChunkedBytes(chunks, size);
    }

    private void ensureRoom() {
        if (position == current.length) {
            current = new byte[sizing.nextLength(current.length)];
            chunks.add(current);
            position = 0;
        }
    }
}
