package dev.interview.concurrency.m13.s11;

// An application's own request context: a private ThreadLocal behind a holder, as 11 §11 recommends.
public final class RequestTenant {

    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    public static final ContextSlot<String> SLOT = new ThreadLocalSlot<>(CURRENT);

    private RequestTenant() {}

    public static String current() {
        return CURRENT.get();
    }

    public static void set(String tenant) {
        CURRENT.set(tenant);
    }

    public static void clear() {
        CURRENT.remove();
    }
}
