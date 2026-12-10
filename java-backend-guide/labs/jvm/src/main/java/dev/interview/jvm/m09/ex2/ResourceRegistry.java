package dev.interview.jvm.m09.ex2;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

// Stands in for a native allocator: a block allocated here stays allocated until someone frees it, whatever happens
// to the Java object that holds its id. It counts frees, so tests can see a leak (0) or a double free (2).
public final class ResourceRegistry {

    private final AtomicLong nextId = new AtomicLong();
    private final Map<Long, Block> blocks = new ConcurrentHashMap<>();

    public long allocate(int capacity) {
        long id = nextId.incrementAndGet();
        blocks.put(id, new Block(new byte[capacity]));
        return id;
    }

    public void put(long id, int index, byte value) {
        live(id).bytes()[index] = value;
    }

    public byte get(long id, int index) {
        return live(id).bytes()[index];
    }

    public void free(long id) {
        Block block = blocks.get(id);
        block.frees().incrementAndGet();
        block.firstFree().countDown();
    }

    public int freeCount(long id) {
        return blocks.get(id).frees().get();
    }

    // A free by a Cleaner happens on the Cleaner's thread, so a caller that wants to see one has to wait for it.
    public boolean awaitFree(long id, Duration limit) throws InterruptedException {
        return blocks.get(id).firstFree().await(limit.toMillis(), TimeUnit.MILLISECONDS);
    }

    // Native code would read freed memory and crash, or worse, not crash; the stand-in fails loudly instead.
    private Block live(long id) {
        Block block = blocks.get(id);
        if (block.frees().get() > 0) {
            throw new IllegalStateException("block " + id + " was freed: use after free");
        }
        return block;
    }

    private record Block(byte[] bytes, AtomicInteger frees, CountDownLatch firstFree) {
        Block(byte[] bytes) {
            this(bytes, new AtomicInteger(), new CountDownLatch(1));
        }
    }
}
