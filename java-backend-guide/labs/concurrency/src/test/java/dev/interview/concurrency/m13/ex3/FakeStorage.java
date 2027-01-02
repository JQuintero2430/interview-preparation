package dev.interview.concurrency.m13.ex3;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

// The remote side in the Ex13.3 tests. By default every upload succeeds; a chunk can be told to fail its first k
// attempts, or every attempt, or to stall on a gate. Every attempt is recorded with its number, its thread and when
// it started and ended, and every successful upload with the bytes that arrived.
final class FakeStorage implements ChunkUploader {

    record Attempt(long index, int number, String thread, long startNanos, long endNanos, boolean succeeded) {}

    private final Gauge gauge;
    private final Map<Long, Integer> failFirst = new ConcurrentHashMap<>();
    private final Map<Long, Gate> stalls = new ConcurrentHashMap<>();
    private final Map<Long, AtomicInteger> attemptsSoFar = new ConcurrentHashMap<>();
    private final List<Attempt> attempts = new CopyOnWriteArrayList<>();
    private final List<Long> uploaded = new CopyOnWriteArrayList<>();
    private final Map<Long, ByteBuffer> contents = new ConcurrentHashMap<>();
    private final Set<Long> uploadedSet = ConcurrentHashMap.newKeySet();
    private final AtomicInteger running = new AtomicInteger();

    FakeStorage(Gauge gauge) {
        this.gauge = gauge;
    }

    FakeStorage failFirst(long index, int times) {
        failFirst.put(index, times);
        return this;
    }

    FakeStorage alwaysFail(long index) {
        return failFirst(index, Integer.MAX_VALUE);
    }

    FakeStorage stallAt(long index, Gate gate) {
        stalls.put(index, gate);
        return this;
    }

    @Override
    public void upload(Chunk chunk) throws IOException, InterruptedException {
        long index = chunk.index();
        int number =
                attemptsSoFar.computeIfAbsent(index, i -> new AtomicInteger()).incrementAndGet();
        long start = System.nanoTime();
        running.incrementAndGet();
        boolean succeeded = false;
        try {
            stallIfAsked(index);
            if (number <= failFirst.getOrDefault(index, 0)) {
                throw new IOException("503 for chunk " + index + ", attempt " + number);
            }
            arrived(chunk);
            succeeded = true;
        } finally {
            running.decrementAndGet();
            attempts.add(
                    new Attempt(index, number, Thread.currentThread().getName(), start, System.nanoTime(), succeeded));
        }
    }

    List<Attempt> attempts() {
        return List.copyOf(attempts);
    }

    List<Attempt> attemptsOf(long index) {
        return attempts.stream().filter(a -> a.index() == index).toList();
    }

    List<Long> uploaded() {
        return List.copyOf(uploaded);
    }

    ByteBuffer contentOf(long index) {
        return contents.get(index);
    }

    boolean hasAllUpTo(long last) {
        return LongStream.rangeClosed(0, last).allMatch(uploadedSet::contains);
    }

    int running() {
        return running.get();
    }

    private void arrived(Chunk chunk) {
        contents.put(chunk.index(), chunk.data());
        uploadedSet.add(chunk.index());
        uploaded.add(chunk.index());
        gauge.out();
    }

    private void stallIfAsked(long index) throws InterruptedException {
        Gate gate = stalls.get(index);
        if (gate != null) {
            gate.pass();
        }
    }
}
