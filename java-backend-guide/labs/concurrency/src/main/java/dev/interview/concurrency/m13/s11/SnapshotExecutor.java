package dev.interview.concurrency.m13.s11;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;

// Decorator: every task given to the delegate carries the context of the thread that submitted it.
public final class SnapshotExecutor implements Executor {

    private final Executor delegate;
    private final List<ContextSlot<?>> slots;

    public SnapshotExecutor(Executor delegate, List<? extends ContextSlot<?>> slots) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.slots = List.copyOf(slots);
    }

    // Called on the submitting thread, so the capture sees that thread's context.
    @Override
    public void execute(Runnable task) {
        delegate.execute(CapturedContext.capture(slots).wrap(task));
    }
}
