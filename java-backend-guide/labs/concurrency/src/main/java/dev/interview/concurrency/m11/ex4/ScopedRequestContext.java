package dev.interview.concurrency.m11.ex4;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

// Exercise 11.4's alternative: the same request context held in a ScopedValue (final in Java 25, JEP 506) instead of
// a ThreadLocal. A binding exists only while run or call executes and is undone when it returns or throws, so there is
// no remove to forget and nothing to leave on a pooled thread. A binding is not inherited by threads an executor
// creates or reuses, so crossing to a pool still needs a capture at submission: wrap.
public final class ScopedRequestContext {

    private static final ScopedValue<RequestContext> CURRENT = ScopedValue.newInstance();

    private ScopedRequestContext() {}

    public static Optional<RequestContext> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    public static void runWith(RequestContext context, Runnable action) {
        ScopedValue.where(CURRENT, Objects.requireNonNull(context, "context")).run(action);
    }

    public static <T> T callWith(RequestContext context, Callable<T> action) throws Exception {
        return ScopedValue.where(CURRENT, Objects.requireNonNull(context, "context"))
                .call(action::call);
    }

    // Captures the submitting thread's binding; a task submitted without one runs as it is, because between tasks a
    // pool thread is outside every binding (bindings end when the call that made them returns).
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        if (!CURRENT.isBound()) {
            return task;
        }
        RequestContext captured = CURRENT.get();
        return () -> ScopedValue.where(CURRENT, captured).run(task);
    }
}
