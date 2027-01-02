package dev.interview.concurrency.m13.ex4;

import dev.interview.concurrency.m13.s11.ContextSlot;
import dev.interview.concurrency.m13.s11.ThreadLocalSlot;

// The holder for the current request's context: a private ThreadLocal behind static methods (11 §11), plus the
// slot through which a snapshot reads and installs it (M13 §11).
public final class CurrentRequest {

    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();

    public static final ContextSlot<RequestContext> SLOT = new ThreadLocalSlot<>(CURRENT);

    private CurrentRequest() {}

    // The calling thread's request, or null when the thread serves none.
    public static RequestContext get() {
        return CURRENT.get();
    }

    public static void set(RequestContext context) {
        SLOT.set(context);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
