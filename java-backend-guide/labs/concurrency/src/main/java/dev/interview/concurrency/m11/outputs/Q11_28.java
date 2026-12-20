package dev.interview.concurrency.m11.outputs;

import dev.interview.concurrency.m11.s11.Request;
import dev.interview.concurrency.m11.s11.RequestHandler;
import dev.interview.concurrency.m11.s11.TenantContext;
import java.util.Objects;

// Q11.28: the tenant filter of a multi-tenant service, before and after the incident. The release added shared
// report links, whose requests carry no tenant, and the filter skips set() for them. Because it also never removes
// the tenant it sets, a tenantless request reads whatever tenant the pooled thread's previous request left behind.
public final class Q11_28 {

    private Q11_28() {}

    // BROKEN on purpose: set only when the request has a tenant, never removed.
    public static final class HeaderTenantFilter implements RequestHandler {

        private final RequestHandler next;

        public HeaderTenantFilter(RequestHandler next) {
            this.next = Objects.requireNonNull(next, "next");
        }

        @Override
        public String handle(Request request) {
            if (request.tenantId() != null) {
                TenantContext.set(request.tenantId());
            }
            return next.handle(request); // a tenantless request runs with the thread's leftover tenant
        }
    }

    // The fix: whoever sets the tenant removes it in finally, so no thread ever goes back to the pool carrying one.
    public static final class ScopedTenantFilter implements RequestHandler {

        private final RequestHandler next;

        public ScopedTenantFilter(RequestHandler next) {
            this.next = Objects.requireNonNull(next, "next");
        }

        @Override
        public String handle(Request request) {
            if (request.tenantId() == null) {
                return next.handle(request); // nothing set here, and no earlier request left anything behind
            }
            TenantContext.set(request.tenantId());
            try {
                return next.handle(request);
            } finally {
                TenantContext.clear();
            }
        }
    }
}
