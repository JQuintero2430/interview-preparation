package dev.interview.jvm.m09.s07;

import java.lang.ref.Cleaner;
import java.lang.ref.Reference;

// try-with-resources releases the handle deterministically; the Cleaner is only the safety net for a caller who
// forgets close().
public final class TrackedResource implements AutoCloseable {

    private static final Cleaner CLEANER = Cleaner.create();

    private final int handle;
    private final Cleaner.Cleanable cleanable;

    public TrackedResource() {
        this.handle = HandleTable.open();
        this.cleanable = CLEANER.register(this, new Release(handle));
    }

    public int handle() {
        return handle;
    }

    public void write(byte value) {
        try {
            HandleTable.write(handle, value);
        } finally {
            // Without the fence, this object could become unreachable after the field read above and the Cleaner
            // could release the handle while the write is still using it.
            Reference.reachabilityFence(this);
        }
    }

    @Override
    public void close() {
        cleanable.clean(); // runs Release at most once, whether close() or the Cleaner gets there first
    }

    // A record nested in a class is implicitly static: it holds the handle number only, never the TrackedResource,
    // so the resource can become phantom reachable.
    private record Release(int handle) implements Runnable {

        @Override
        public void run() {
            HandleTable.release(handle);
        }
    }
}
