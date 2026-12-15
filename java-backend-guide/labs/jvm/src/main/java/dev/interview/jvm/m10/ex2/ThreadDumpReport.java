package dev.interview.jvm.m10.ex2;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Stream;

// The analysis of a `jcmd <pid> Thread.print -l` (or `jstack -l <pid>`) dump from JDK 25, as a Facade over the
// parser (DumpParser), the wait-for graph (WaitForGraph) and the comparison of several dumps (StuckThreads).
// Dumps are taken with -l: without it the dump does not name the owner of a ReentrantLock, and neither can this report.
public final class ThreadDumpReport {

    // A lock and the threads blocked on it; owner is empty when the dump names no holder (a Semaphore, a latch).
    public record Contention(LockRef lock, Optional<String> owner, List<String> waiters) {}

    // The top frames (methods only) that several RUNNABLE threads share, and those threads.
    public record HotStack(List<String> methods, List<String> threads) {}

    // A thread found in the same state and top method in every dump; cpuGrowthMillis is the CPU time it used between
    // the first dump and the last (flat: waiting; growing: looping).
    public record StuckThread(String name, Thread.State state, String method, OptionalDouble cpuGrowthMillis) {}

    private final List<ThreadEntry> threads;
    private final int unknownLines;
    private final List<Set<String>> reportedDeadlocks;

    ThreadDumpReport(List<ThreadEntry> threads, int unknownLines, List<Set<String>> reportedDeadlocks) {
        this.threads = List.copyOf(threads);
        this.unknownLines = unknownLines;
        this.reportedDeadlocks = reportedDeadlocks.stream().map(Set::copyOf).toList();
    }

    public static ThreadDumpReport parse(Stream<String> lines) {
        return DumpParser.parse(lines);
    }

    // (1) Every platform thread of the dump, Java threads and the JVM's own, in dump order.
    public List<ThreadEntry> threads() {
        return threads;
    }

    public Optional<ThreadEntry> thread(String name) {
        return threads.stream().filter(thread -> thread.name().equals(name)).findFirst();
    }

    // (1) Lines no rule of the parser recognised: skipped and counted, never fatal.
    public int unknownLines() {
        return unknownLines;
    }

    // (2) Java threads per Thread.State, in the enum's order; the JVM's own threads have no Java state.
    public Map<Thread.State, List<String>> byState() {
        return threads.stream()
                .filter(thread -> thread.state().isPresent())
                .collect(groupingBy(
                        thread -> thread.state().orElseThrow(),
                        () -> new EnumMap<>(Thread.State.class),
                        mapping(ThreadEntry::name, toList())));
    }

    // (3) Every lock with blocked threads, ranked by the number of waiters.
    public List<Contention> contention() {
        return new WaitForGraph(threads).contention();
    }

    // (4) Deadlock cycles found from the wait-for graph, independent of the dump's own report.
    public List<Set<String>> deadlocks() {
        return new WaitForGraph(threads).deadlocks();
    }

    // (4) The cycles the JVM printed under "Found one Java-level deadlock:", for comparison.
    public List<Set<String>> reportedDeadlocks() {
        return reportedDeadlocks;
    }

    // (5) Groups RUNNABLE threads by their top `depth` methods and ranks the groups by size (ties in dump order).
    public List<HotStack> hotStacks(int depth, int limit) {
        Map<List<String>, List<String>> byPrefix = threads.stream()
                .filter(thread -> thread.state().equals(Optional.of(Thread.State.RUNNABLE)))
                .filter(thread -> !thread.frames().isEmpty())
                .collect(groupingBy(
                        thread -> topMethods(thread, depth), LinkedHashMap::new, mapping(ThreadEntry::name, toList())));
        return byPrefix.entrySet().stream()
                .map(entry -> new HotStack(entry.getKey(), entry.getValue()))
                .sorted(comparing((HotStack hot) -> hot.threads().size()).reversed())
                .limit(limit)
                .toList();
    }

    // (6) Threads in the same state and top method in every dump, dumps given oldest first.
    public static List<StuckThread> stuck(List<ThreadDumpReport> dumps) {
        return StuckThreads.find(dumps);
    }

    private static List<String> topMethods(ThreadEntry thread, int depth) {
        return thread.frames().stream().limit(depth).map(Frame::method).toList();
    }
}
