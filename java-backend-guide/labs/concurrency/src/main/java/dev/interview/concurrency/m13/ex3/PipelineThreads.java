package dev.interview.concurrency.m13.ex3;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadFactory;

// Names every thread of one pipeline and remembers it (Ex13.3), so stop() can wait for the threads themselves to end.
// awaitTermination on a pool is not enough for "no thread alive": the last worker signals termination from inside its
// own run (processWorkerExit removes it, then tryTerminate), so the thread may still be alive when the wait returns.
// Thread.join(Duration) throws for a thread never started, so threads still NEW are skipped.
final class PipelineThreads {

    private final String name;
    private final List<Thread> created = new CopyOnWriteArrayList<>();

    PipelineThreads(String name) {
        this.name = name;
    }

    ThreadFactory factory(String role) {
        ThreadFactory named =
                Thread.ofPlatform().name(name + "-" + role + "-", 1).factory(); // non-daemon
        return task -> {
            Thread thread = named.newThread(task);
            created.add(thread);
            return thread;
        };
    }

    // True when every thread that was started has ended within the bound.
    boolean joinAll(Duration bound) throws InterruptedException {
        long deadline = System.nanoTime() + bound.toNanos();
        for (Thread thread : created) {
            Duration left = Duration.ofNanos(Math.max(0, deadline - System.nanoTime()));
            if (thread.getState() != Thread.State.NEW && !thread.join(left)) {
                return false;
            }
        }
        return true;
    }
}
