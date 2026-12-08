package dev.interview.jvm.m09.s07;

import java.lang.ref.Cleaner;

// The bug Cleaner's Javadoc warns about: the cleaning action reads a field, so the lambda captures this. The Cleaner
// holds the action strongly, the action holds the object, and the object never becomes phantom reachable.
public final class CapturingResource implements AutoCloseable {

    private static final Cleaner CLEANER = Cleaner.create();

    private final int handle;
    private final Cleaner.Cleanable cleanable;

    public CapturingResource() {
        this.handle = HandleTable.open();
        this.cleanable = CLEANER.register(this, () -> HandleTable.release(this.handle));
    }

    public int handle() {
        return handle;
    }

    @Override
    public void close() {
        cleanable.clean();
    }
}
