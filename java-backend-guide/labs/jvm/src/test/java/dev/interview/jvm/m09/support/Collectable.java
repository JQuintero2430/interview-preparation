package dev.interview.jvm.m09.support;

import java.lang.ref.WeakReference;
import java.time.Duration;

// Bounded reachability polling for M09 tests. System.gc() is a request the JVM may ignore, so a test asks several
// times within a time limit and reports whether the weak reference was cleared, never assuming one call suffices.
public final class Collectable {

    private static final int MAX_GC_REQUESTS = 20;

    private Collectable() {}

    public static boolean awaitCleared(WeakReference<?> reference, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        for (int i = 0; i < MAX_GC_REQUESTS && System.nanoTime() < deadline; i++) {
            if (reference.refersTo(null)) {
                return true;
            }
            System.gc();
        }
        return reference.refersTo(null);
    }
}
