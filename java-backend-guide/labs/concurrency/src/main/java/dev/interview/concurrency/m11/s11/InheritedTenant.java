package dev.interview.concurrency.m11.s11;

import java.util.Optional;

// The same idea as TenantContext with an InheritableThreadLocal (M11 §11): a thread created while this thread has a
// value starts with a copy of it. The copy is made once, in the Thread constructor, on the creating thread; nothing is
// copied when a task is later handed to an existing thread, and later changes on either side are not shared.
public final class InheritedTenant {

    private static final InheritableThreadLocal<String> TENANT = new InheritableThreadLocal<>();

    private InheritedTenant() {}

    public static void set(String tenantId) {
        TENANT.set(tenantId);
    }

    public static Optional<String> current() {
        return Optional.ofNullable(TENANT.get());
    }

    public static void clear() {
        TENANT.remove();
    }
}
