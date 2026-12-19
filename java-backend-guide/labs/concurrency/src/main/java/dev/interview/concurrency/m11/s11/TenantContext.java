package dev.interview.concurrency.m11.s11;

import java.util.Objects;
import java.util.Optional;

// The current request's tenant, kept per thread so that code deep in the call stack can read it without a parameter
// (M11 §11). The ThreadLocal is a private static final field, the usual shape: one ThreadLocal object for the whole
// application, one value per thread. Whoever calls set must call clear on the same thread when the unit of work ends,
// or the value stays on that thread for the next piece of work it runs.
public final class TenantContext {

    private static final ThreadLocal<String> TENANT = new ThreadLocal<>();

    private TenantContext() {}

    public static void set(String tenantId) {
        TENANT.set(Objects.requireNonNull(tenantId, "tenantId"));
    }

    public static Optional<String> current() {
        return Optional.ofNullable(TENANT.get());
    }

    // remove(), not set(null): it deletes this thread's entry from its ThreadLocalMap instead of keeping an entry whose
    // value is null.
    public static void clear() {
        TENANT.remove();
    }
}
