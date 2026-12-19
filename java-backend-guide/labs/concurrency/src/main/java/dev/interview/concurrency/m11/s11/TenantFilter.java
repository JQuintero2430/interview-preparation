package dev.interview.concurrency.m11.s11;

import java.util.Objects;

// The fix (M11 §11): the code that sets the ThreadLocal removes it, in a finally block, at the same boundary. The value
// lives exactly as long as the request, whether the handler returns or throws, and the thread goes back to its pool
// with no tenant on it.
public final class TenantFilter implements RequestHandler {

    private final RequestHandler next;

    public TenantFilter(RequestHandler next) {
        this.next = Objects.requireNonNull(next, "next");
    }

    @Override
    public String handle(Request request) {
        TenantContext.set(request.tenantId());
        try {
            return next.handle(request);
        } finally {
            TenantContext.clear();
        }
    }
}
