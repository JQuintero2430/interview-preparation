package dev.interview.concurrency.m13.s03;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;

// Test-side factory for M13 §3: daemon threads named <prefix>-1, <prefix>-2, ..., every created thread kept in order,
// and every exception that escapes a task recorded instead of printed. Daemon, so a test that fails before its
// finally block cannot keep the surefire JVM alive.
final class RecordingThreadFactory implements ThreadFactory {

    private final ThreadFactory delegate;
    private final List<Thread> created = new CopyOnWriteArrayList<>();
    private final List<Throwable> uncaught = new CopyOnWriteArrayList<>();

    RecordingThreadFactory(String prefix) {
        this.delegate = Thread.ofPlatform()
                .name(prefix + "-", 1)
                .daemon()
                .uncaughtExceptionHandler((thread, error) -> uncaught.add(error))
                .factory();
    }

    @Override
    public Thread newThread(Runnable worker) {
        Thread thread = delegate.newThread(worker);
        created.add(thread);
        return thread;
    }

    List<Thread> created() {
        return List.copyOf(created);
    }

    List<Throwable> uncaught() {
        return List.copyOf(uncaught);
    }
}
