package dev.interview.concurrency.m12.s12;

import java.lang.management.ThreadInfo;

// M12 §12: one thread's synchronization statistics, copied out of a ThreadInfo. Times are in milliseconds and are
// -1 while contention monitoring is disabled; counts are kept either way.
public record ThreadContention(
        long id,
        String name,
        Thread.State state,
        long blockedCount,
        long blockedMillis,
        long waitedCount,
        long waitedMillis,
        String lockName,
        String lockOwnerName) {

    public static ThreadContention of(ThreadInfo info) {
        return new ThreadContention(
                info.getThreadId(),
                info.getThreadName(),
                info.getThreadState(),
                info.getBlockedCount(),
                info.getBlockedTime(),
                info.getWaitedCount(),
                info.getWaitedTime(),
                info.getLockName(),
                info.getLockOwnerName());
    }
}
