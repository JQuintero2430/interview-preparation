package dev.interview.jvm.m10.s11;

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

// An in-process `top -H`: read every platform thread's CPU time twice and rank the threads by how much CPU each used
// between the two readings. The total since start says which thread was busy at some point; the difference says which
// one is busy now, which is the question during a CPU spike. Virtual threads, threads that ended and a JVM with CPU
// time measurement switched off report -1, so they are left out; a virtual thread's CPU shows on its carrier thread.
public final class HotThreads {

    public record ThreadCpu(long threadId, String name, long cpuNanos) {}

    private final ThreadMXBean threads;

    public HotThreads(ThreadMXBean threads) {
        this.threads = threads;
    }

    public static HotThreads ofThisJvm() {
        return new HotThreads(ManagementFactory.getThreadMXBean());
    }

    // One reading: the CPU time used so far by each live platform thread, keyed by thread id (ids are never reused).
    public Map<Long, ThreadCpu> sample() {
        return Arrays.stream(threads.getThreadInfo(threads.getAllThreadIds()))
                .filter(Objects::nonNull) // the thread ended between the two calls
                .map(info -> new ThreadCpu(info.getThreadId(), info.getThreadName(), cpuOf(info)))
                .filter(thread -> thread.cpuNanos() >= 0)
                .collect(Collectors.toUnmodifiableMap(ThreadCpu::threadId, Function.identity()));
    }

    // The threads that used the most CPU between the two readings, busiest first. A thread missing from the first
    // reading started in between, so all of its CPU time counts.
    public static List<ThreadCpu> busiest(Map<Long, ThreadCpu> before, Map<Long, ThreadCpu> after, int limit) {
        return after.values().stream()
                .map(thread -> new ThreadCpu(thread.threadId(), thread.name(), usedSince(before, thread)))
                .sorted(Comparator.comparingLong(ThreadCpu::cpuNanos).reversed())
                .limit(limit)
                .toList();
    }

    private long cpuOf(ThreadInfo info) {
        return threads.getThreadCpuTime(info.getThreadId());
    }

    private static long usedSince(Map<Long, ThreadCpu> before, ThreadCpu now) {
        ThreadCpu then = before.get(now.threadId());
        return then == null ? now.cpuNanos() : now.cpuNanos() - then.cpuNanos();
    }
}
