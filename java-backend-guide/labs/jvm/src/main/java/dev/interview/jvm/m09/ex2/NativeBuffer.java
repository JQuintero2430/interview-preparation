package dev.interview.jvm.m09.ex2;

// The legacy class the exercise retires. It frees its block in finalize "in case the caller forgets": the free
// waits for a collection, runs on the single Finalizer thread, and never tells anyone that a caller forgot.
public class NativeBuffer {

    private final ResourceRegistry registry;
    private final long id;

    public NativeBuffer(ResourceRegistry registry, int capacity) {
        this.registry = registry;
        this.id = registry.allocate(capacity);
    }

    public long id() {
        return id;
    }

    public void put(int index, byte value) {
        registry.put(id, index, value);
    }

    public byte get(int index) {
        return registry.get(id, index);
    }

    @Override
    @SuppressWarnings("removal")
    protected void finalize() {
        registry.free(id);
    }
}
