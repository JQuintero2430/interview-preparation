package dev.interview.concurrency.m12.s06;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

// M12 §6: a cache entry that counts its own hits. The count is an int field of the entry, updated atomically through
// one static final VarHandle shared by every entry, so a million entries carry a million ints and no AtomicInteger
// objects.
public final class CacheEntry {

    private static final VarHandle HITS;

    static {
        try {
            HITS = MethodHandles.lookup().findVarHandle(CacheEntry.class, "hits", int.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private final String key;
    private final String value;
    private volatile int hits;

    public CacheEntry(String key, String value) {
        this.key = key;
        this.value = value;
    }

    // Counts one hit and returns the new count. The cast tells javac the call site's return type: int.
    public int recordHit() {
        return (int) HITS.getAndAdd(this, 1) + 1;
    }

    public int hits() {
        return hits;
    }

    public String key() {
        return key;
    }

    public String value() {
        return value;
    }
}
