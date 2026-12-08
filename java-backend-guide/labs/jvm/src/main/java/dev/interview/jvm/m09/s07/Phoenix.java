package dev.interview.jvm.m09.s07;

import java.util.concurrent.atomic.AtomicInteger;

// Finalization, shown so that its replacement makes sense: Object.finalize is deprecated for removal (JEP 421).
// The finalizer stores this in a static field, which makes the object strongly reachable again (resurrection).
public final class Phoenix {

    private static volatile Phoenix saved;

    private final AtomicInteger finalizeCalls;

    public Phoenix(AtomicInteger finalizeCalls) {
        this.finalizeCalls = finalizeCalls;
    }

    public static Phoenix takeSaved() {
        Phoenix resurrected = saved;
        saved = null;
        return resurrected;
    }

    @Override
    @SuppressWarnings("removal")
    protected void finalize() {
        finalizeCalls.incrementAndGet();
        saved = this;
    }
}
