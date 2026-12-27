package dev.interview.concurrency.m12.ex3;

import dev.interview.concurrency.m12.support.Threads;
import java.time.Duration;
import java.util.concurrent.Callable;

// Test side: one call on its own daemon thread, remembering its result or what it threw. finish() decides "still
// running" from Thread.join(Duration)'s own result, never from isAlive() after the join (the HOUSE-39 note).
final class Attempt<T> {

    private final Thread thread;
    private volatile T result;
    private volatile Throwable thrown;

    private Attempt(String name, Callable<T> call) {
        this.thread = Threads.startDaemon(name, () -> run(call));
    }

    static <T> Attempt<T> start(String name, Callable<T> call) {
        return new Attempt<>(name, call);
    }

    Thread thread() {
        return thread;
    }

    // Waits for the call to end within the bound, then returns its result; the join's happens-before edge makes the
    // fields visible.
    T result(Duration bound) throws InterruptedException {
        finish(bound);
        if (thrown != null) {
            throw new AssertionError(thread.getName() + " threw", thrown);
        }
        return result;
    }

    Throwable thrown(Duration bound) throws InterruptedException {
        finish(bound);
        if (thrown == null) {
            throw new AssertionError(thread.getName() + " returned " + result + " instead of throwing");
        }
        return thrown;
    }

    private void finish(Duration bound) throws InterruptedException {
        if (!thread.join(bound)) {
            throw new AssertionError(thread.getName() + " is still running after " + bound);
        }
    }

    private void run(Callable<T> call) {
        try {
            result = call.call();
        } catch (Throwable e) {
            thrown = e;
        }
    }
}
