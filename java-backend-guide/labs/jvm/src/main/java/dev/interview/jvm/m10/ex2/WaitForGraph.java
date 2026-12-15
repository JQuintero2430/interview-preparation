package dev.interview.jvm.m10.ex2;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toList;

import dev.interview.jvm.m10.ex2.ThreadDumpReport.Contention;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

// The "waits for a lock held by" relation of one dump: thread -> the lock it is blocked on -> the thread that holds
// that lock. Contention reads the relation per lock; deadlocks are its cycles. A lock nobody is shown to hold (a
// Semaphore, a latch, a ReentrantLock in a dump taken without -l) ends a path: the dump cannot say who would release
// it.
final class WaitForGraph {

    private final List<ThreadEntry> threads;
    private final Map<String, ThreadEntry> ownerByAddress = new HashMap<>();

    WaitForGraph(List<ThreadEntry> threads) {
        this.threads = threads;
        threads.forEach(thread -> thread.held().forEach(lock -> ownerByAddress.putIfAbsent(lock.address(), thread)));
    }

    // Every lock at least one thread is blocked on, the most waited-for first (ties in dump order).
    List<Contention> contention() {
        Map<LockRef, List<String>> waiters = threads.stream()
                .filter(thread -> thread.blockedOn().isPresent())
                .collect(groupingBy(
                        thread -> thread.blockedOn().orElseThrow(),
                        LinkedHashMap::new,
                        mapping(ThreadEntry::name, toList())));
        return waiters.entrySet().stream()
                .map(entry -> new Contention(entry.getKey(), ownerName(entry.getKey()), entry.getValue()))
                .sorted(comparing(
                                (Contention contention) -> contention.waiters().size())
                        .reversed())
                .toList();
    }

    // Each cycle once, as the sorted names of its threads. Threads that wait for a deadlocked thread without being
    // part of the cycle are not in it.
    List<Set<String>> deadlocks() {
        Set<ThreadEntry> settled = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Set<String>> cycles = new ArrayList<>();
        threads.forEach(start -> cycleFrom(start, settled).ifPresent(cycles::add));
        return cycles;
    }

    // Each thread waits for at most one lock, so the walk from a thread is a single path: it ends at a thread that
    // waits for nothing or for a lock without a known owner, reaches a thread an earlier walk settled, or runs into
    // itself, and only the last case is a new cycle.
    private Optional<Set<String>> cycleFrom(ThreadEntry start, Set<ThreadEntry> settled) {
        Map<ThreadEntry, Integer> position = new IdentityHashMap<>();
        List<ThreadEntry> path = new ArrayList<>();
        ThreadEntry current = start;
        while (current != null && !settled.contains(current) && !position.containsKey(current)) {
            position.put(current, path.size());
            path.add(current);
            current = next(current);
        }
        settled.addAll(path);
        if (current == null || !position.containsKey(current)) {
            return Optional.empty();
        }
        return Optional.of(path.subList(position.get(current), path.size()).stream()
                .map(ThreadEntry::name)
                .collect(toCollection(TreeSet::new)));
    }

    private ThreadEntry next(ThreadEntry thread) {
        return thread.blockedOn()
                .map(lock -> ownerByAddress.get(lock.address()))
                .orElse(null);
    }

    private Optional<String> ownerName(LockRef lock) {
        return Optional.ofNullable(ownerByAddress.get(lock.address())).map(ThreadEntry::name);
    }
}
