package dev.interview.jvm.m08.s05;

// A per-thread slot owned by the host. A value a plugin leaves in it stays reachable from the thread
// (a pooled thread lives much longer than one plugin deployment) until remove() is called.
public final class RequestContext {

    private static final ThreadLocal<Object> CURRENT = new ThreadLocal<>();

    private RequestContext() {}

    public static void set(Object value) {
        CURRENT.set(value);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
