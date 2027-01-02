package dev.interview.concurrency.m13.ex3;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

// A file of `chunks` chunks whose content is "chunk-<index>" (Ex13.3 tests). It records every index asked for and the
// thread that asked, which is the pipeline's reader. A read can be made to fail, or to stall on a gate the way a read
// on an interruptible channel does: an interrupt ends it with ClosedByInterruptException.
final class FakeFile implements ChunkSource {

    private final int chunks;
    private final Gauge gauge;
    private final List<Long> reads = new CopyOnWriteArrayList<>();
    private final Map<Long, IOException> failures = new ConcurrentHashMap<>();
    private final Map<Long, Gate> stalls = new ConcurrentHashMap<>();
    private volatile Thread reader;

    FakeFile(int chunks, Gauge gauge) {
        this.chunks = chunks;
        this.gauge = gauge;
    }

    static Chunk chunk(long index) {
        return new Chunk(index, ByteBuffer.wrap(("chunk-" + index).getBytes(UTF_8)));
    }

    FakeFile failAt(long index, IOException failure) {
        failures.put(index, failure);
        return this;
    }

    FakeFile stallAt(long index, Gate gate) {
        stalls.put(index, gate);
        return this;
    }

    @Override
    public Optional<Chunk> read(long index) throws IOException {
        reader = Thread.currentThread();
        reads.add(index);
        stallIfAsked(index);
        if (failures.containsKey(index)) {
            throw failures.get(index);
        }
        if (index >= chunks) {
            return Optional.empty();
        }
        gauge.in();
        return Optional.of(chunk(index));
    }

    List<Long> reads() {
        return List.copyOf(reads);
    }

    Thread reader() {
        return reader;
    }

    private void stallIfAsked(long index) throws IOException {
        Gate gate = stalls.get(index);
        if (gate == null) {
            return;
        }
        try {
            gate.pass();
        } catch (InterruptedException e) {
            throw new ClosedByInterruptException();
        }
    }
}
