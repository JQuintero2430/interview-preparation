package dev.interview.jvm.m08.s06;

import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.atomic.AtomicInteger;

// A bootstrap method for invokedynamic that counts how often the JVM calls it. The JVM calls a bootstrap method
// to link a call site; after that, the site invokes the returned CallSite's target directly.
public final class CountingBootstrap {

    private static final AtomicInteger LINKS = new AtomicInteger();
    private static final AtomicInteger FAILED_LINKS = new AtomicInteger();

    private CountingBootstrap() {}

    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type)
            throws ReflectiveOperationException {
        LINKS.incrementAndGet();
        MethodHandle target = MethodHandles.lookup().findStatic(CountingBootstrap.class, "greeting", type);
        return new ConstantCallSite(target);
    }

    // A bootstrap method that cannot produce a target, as one whose target method was removed would.
    public static CallSite broken(MethodHandles.Lookup caller, String name, MethodType type) {
        FAILED_LINKS.incrementAndGet();
        throw new IllegalStateException("no target for " + name);
    }

    public static String greeting() {
        return "linked";
    }

    public static int links() {
        return LINKS.get();
    }

    public static int failedLinks() {
        return FAILED_LINKS.get();
    }
}
