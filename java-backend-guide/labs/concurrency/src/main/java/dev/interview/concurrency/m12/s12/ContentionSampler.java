package dev.interview.concurrency.m12.s12;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

// M12 §12: in-process contention evidence from ThreadMXBean. Take a snapshot, let the load run, take another, and
// rank threads by the time they spent BLOCKED on monitors in between. Covers platform threads only.
public final class ContentionSampler {

    public record Delta(String thread, long blockedCount, long blockedMillis, long waitedCount, long waitedMillis) {}

    private final ThreadMXBean threads;

    public ContentionSampler(ThreadMXBean threads) {
        this.threads = threads;
    }

    public static ContentionSampler platform() {
        return new ContentionSampler(ManagementFactory.getThreadMXBean());
    }

    // Changes the setting only if monitoring is off; calling the setter while it is on changes nothing. Switching it
    // off and on again resets every thread's accumulated times, so enable once and compare snapshots. Returns whether
    // it was already on, so a caller that turned it on can turn it off again.
    public boolean enable() {
        boolean wasEnabled = threads.isThreadContentionMonitoringEnabled();
        if (!wasEnabled) {
            threads.setThreadContentionMonitoringEnabled(true);
        }
        return wasEnabled;
    }

    public void disable() {
        threads.setThreadContentionMonitoringEnabled(false);
    }

    public Map<Long, ThreadContention> snapshot() {
        ThreadInfo[] infos = threads.getThreadInfo(threads.getAllThreadIds(), 0);
        return Arrays.stream(infos)
                .filter(Objects::nonNull) // a thread that ended between the two calls has no info
                .map(ThreadContention::of)
                .collect(Collectors.toMap(ThreadContention::id, Function.identity()));
    }

    public static List<Delta> hottest(
            Map<Long, ThreadContention> before, Map<Long, ThreadContention> after, int limit) {
        return after.values().stream()
                .filter(now -> before.containsKey(now.id()))
                .map(now -> between(before.get(now.id()), now))
                .sorted(Comparator.comparingLong(Delta::blockedMillis).reversed())
                .limit(limit)
                .toList();
    }

    private static Delta between(ThreadContention then, ThreadContention now) {
        return new Delta(
                now.name(),
                now.blockedCount() - then.blockedCount(),
                now.blockedMillis() - then.blockedMillis(),
                now.waitedCount() - then.waitedCount(),
                now.waitedMillis() - then.waitedMillis());
    }
}
