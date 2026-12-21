package dev.interview.concurrency.m11.ex4;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

// Exercise 11.4's request context: who the current unit of work acts for (M11 §11, §12). The record is immutable, so
// the same instance can be handed to another thread without a lock. The ThreadLocal is private: code reads the context
// with current() and can only install one for the length of a call (runWith, callWith), which puts the previous value
// back in a finally block. There is no public set, so no code path can leave a context on a pooled thread.
public record RequestContext(String tenantId, String userId) {

    private static final ThreadLocal<RequestContext> CURRENT = new ThreadLocal<>();

    public RequestContext {
        requireText(tenantId, "tenantId");
        requireText(userId, "userId");
    }

    public static Optional<RequestContext> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    // Runs the action with this context installed on the calling thread; afterwards, whether the action returned or
    // threw, the thread has exactly the context it had before (none, at a request boundary).
    public static void runWith(RequestContext context, Runnable action) {
        Objects.requireNonNull(action, "action");
        RequestContext previous = install(Objects.requireNonNull(context, "context"));
        try {
            action.run();
        } finally {
            install(previous);
        }
    }

    public static <T> T callWith(RequestContext context, Callable<T> action) throws Exception {
        Objects.requireNonNull(action, "action");
        RequestContext previous = install(Objects.requireNonNull(context, "context"));
        try {
            return action.call();
        } finally {
            install(previous);
        }
    }

    // Captures the calling thread's context now, at submission, and returns a task that runs with exactly that context
    // (or with none, if there was none) on whichever thread later runs it.
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        RequestContext captured = CURRENT.get();
        return () -> {
            RequestContext previous = install(captured);
            try {
                task.run();
            } finally {
                install(previous);
            }
        };
    }

    // Installs the given context (null means none) and returns the one it replaced. remove(), not set(null), so a
    // thread with no context has no entry in its ThreadLocalMap.
    private static RequestContext install(RequestContext context) {
        RequestContext previous = CURRENT.get();
        if (context == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(context);
        }
        return previous;
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
