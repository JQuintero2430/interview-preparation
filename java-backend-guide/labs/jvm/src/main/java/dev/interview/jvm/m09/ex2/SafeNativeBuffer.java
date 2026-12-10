package dev.interview.jvm.m09.ex2;

import java.lang.ref.Cleaner;
import java.lang.ref.Reference;

// The replacement for NativeBuffer. close() frees the block deterministically, exactly once; the Cleaner is only a
// safety net for a caller who forgets close(), and when it fires it logs the leak.
public final class SafeNativeBuffer implements AutoCloseable {

    // One Cleaner, so one thread, for every buffer of the library.
    private static final Cleaner CLEANER = Cleaner.create();
    private static final System.Logger LOG = System.getLogger(SafeNativeBuffer.class.getName());

    private final ResourceRegistry registry;
    private final long id;
    private final Release release;
    private final Cleaner.Cleanable cleanable;

    public SafeNativeBuffer(ResourceRegistry registry, int capacity) {
        this.registry = registry;
        this.id = registry.allocate(capacity);
        this.release = new Release(registry, id);
        this.cleanable = CLEANER.register(this, release);
    }

    public long id() {
        return id;
    }

    public void put(int index, byte value) {
        try {
            release.checkOpen();
            registry.put(id, index, value);
        } finally {
            // The fields are read before the call; without the fence this object could become unreachable there,
            // and the Cleaner could free the block while put() is still writing to it.
            Reference.reachabilityFence(this);
        }
    }

    public byte get(int index) {
        try {
            release.checkOpen();
            return registry.get(id, index);
        } finally {
            Reference.reachabilityFence(this);
        }
    }

    @Override
    public void close() {
        try {
            release.closedByOwner();
            cleanable.clean(); // runs Release at most once, whoever gets there first and however many times
        } finally {
            // Keeps this reachable until clean() has unregistered the action, so the Cleaner can never run it in
            // the middle of close() and log a leak that is not one.
            Reference.reachabilityFence(this);
        }
    }

    // Static nested: it has no hidden reference to the SafeNativeBuffer, which therefore can become phantom
    // reachable. It holds only what the free needs, the registry and the block id.
    static final class Release implements Runnable {

        private final ResourceRegistry registry;
        private final long id;
        private volatile boolean closedByOwner;
        private volatile boolean released;

        Release(ResourceRegistry registry, long id) {
            this.registry = registry;
            this.id = id;
        }

        void closedByOwner() {
            closedByOwner = true;
        }

        void checkOpen() {
            if (released) {
                throw new IllegalStateException("buffer " + id + " is closed");
            }
        }

        @Override
        public void run() {
            released = true;
            if (!closedByOwner) {
                LOG.log(
                        System.Logger.Level.WARNING,
                        "buffer {0} leaked, released by Cleaner: close() was never called",
                        Long.toString(id));
            }
            registry.free(id);
        }
    }
}
