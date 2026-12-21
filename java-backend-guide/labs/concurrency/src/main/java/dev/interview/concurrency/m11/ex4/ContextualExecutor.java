package dev.interview.concurrency.m11.ex4;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;

// Exercise 11.4's executor: a Decorator over any ExecutorService that hands each task the context of the thread that
// submitted it (M11 §11). AbstractExecutorService turns submit, invokeAll and invokeAny into calls to execute on the
// submitting thread, so execute is the single place where the context is captured. How it is captured and installed is
// a Strategy (the task decorator): RequestContext::wrap for the ThreadLocal version, ScopedRequestContext::wrap for
// the scoped-value one. Lifecycle methods go straight to the delegate.
public final class ContextualExecutor extends AbstractExecutorService {

    private final ExecutorService delegate;
    private final UnaryOperator<Runnable> taskDecorator;

    public ContextualExecutor(ExecutorService delegate, UnaryOperator<Runnable> taskDecorator) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.taskDecorator = Objects.requireNonNull(taskDecorator, "taskDecorator");
    }

    public static ContextualExecutor propagatingRequestContext(ExecutorService delegate) {
        return new ContextualExecutor(delegate, RequestContext::wrap);
    }

    // Runs on the submitting thread: the decorator captures that thread's context here, before the hand-off.
    @Override
    public void execute(Runnable command) {
        delegate.execute(taskDecorator.apply(Objects.requireNonNull(command, "command")));
    }

    @Override
    public void shutdown() {
        delegate.shutdown();
    }

    // The tasks returned are the decorated wrappers that the delegate was given, not the Futures that submit returned.
    @Override
    public List<Runnable> shutdownNow() {
        return delegate.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
        return delegate.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        return delegate.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return delegate.awaitTermination(timeout, unit);
    }
}
