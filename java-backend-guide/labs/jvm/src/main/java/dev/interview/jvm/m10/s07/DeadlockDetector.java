package dev.interview.jvm.m10.s07;

import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

// In-process deadlock check, the API behind a health indicator or a watchdog log line: which platform threads are
// in a cycle, what each one waits for, and who holds it. It uses findDeadlockedThreads, which covers monitors and
// ownable synchronizers (ReentrantLock, the write lock of ReentrantReadWriteLock); findMonitorDeadlockedThreads
// covers monitors only.
public final class DeadlockDetector {

    private final ThreadMXBean threads;

    public DeadlockDetector(ThreadMXBean threads) {
        this.threads = threads;
    }

    public record DeadlockedThread(String name, Thread.State state, String waitingFor, String heldBy) {}

    public List<DeadlockedThread> find() {
        long[] ids = threads.findDeadlockedThreads(); // null, not an empty array, when there is no deadlock
        if (ids == null) {
            return List.of();
        }
        return Arrays.stream(threads.getThreadInfo(ids, false, false))
                .filter(Objects::nonNull) // a thread that ended between the two calls has no ThreadInfo
                .map(DeadlockDetector::describe)
                .toList();
    }

    private static DeadlockedThread describe(ThreadInfo info) {
        return new DeadlockedThread(
                info.getThreadName(), info.getThreadState(), info.getLockName(), info.getLockOwnerName());
    }
}
