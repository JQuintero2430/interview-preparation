package dev.interview.concurrency.m11.s11;

import java.util.Objects;

// The bug of M11 §11 (do not copy): it sets the tenant for the request and never removes it. On a pooled thread the
// value outlives the request, so the next work that thread runs without setting a tenant of its own sees this one.
public final class LeakyTenantFilter implements RequestHandler {

    private final RequestHandler next;

    public LeakyTenantFilter(RequestHandler next) {
        this.next = Objects.requireNonNull(next, "next");
    }

    @Override
    public String handle(Request request) {
        TenantContext.set(request.tenantId());
        return next.handle(request);
    }
}
