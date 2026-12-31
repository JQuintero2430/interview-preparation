package dev.interview.concurrency.m13.s11;

import java.util.concurrent.Executor;

// The common hand-written version: it installs the caller's value and removes it in finally.
final class ClearingExecutor implements Executor {

    private final Executor delegate;
    private final ThreadLocal<String> local;

    ClearingExecutor(Executor delegate, ThreadLocal<String> local) {
        this.delegate = delegate;
        this.local = local;
    }

    @Override
    public void execute(Runnable task) {
        String captured = local.get();
        delegate.execute(() -> {
            local.set(captured);
            try {
                task.run();
            } finally {
                local.remove();
            }
        });
    }
}
