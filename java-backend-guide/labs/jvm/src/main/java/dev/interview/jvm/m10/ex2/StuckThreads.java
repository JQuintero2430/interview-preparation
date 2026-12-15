package dev.interview.jvm.m10.ex2;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import dev.interview.jvm.m10.ex2.ThreadDumpReport.StuckThread;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

// Compares several dumps of one JVM, taken seconds apart. A thread is matched across dumps by its Java id (#30, the
// value of Thread.threadId(), which its Javadoc calls unique and unchanged during the thread's lifetime); names can
// repeat, and a pool may replace a thread with a new one of the same name. A thread is stuck when every dump shows it
// in the same state with the same top method.
final class StuckThreads {

    private StuckThreads() {}

    static List<StuckThread> find(List<ThreadDumpReport> dumps) {
        if (dumps.size() < 2) {
            throw new IllegalArgumentException("comparing needs at least two dumps, got " + dumps.size());
        }
        List<Map<Long, ThreadEntry>> byId =
                dumps.stream().map(StuckThreads::index).toList();
        return byId.getLast().values().stream()
                .filter(last -> last.topFrame().isPresent())
                .filter(last -> byId.stream().allMatch(dump -> samePlace(dump.get(id(last)), last)))
                .map(last -> stuck(byId.getFirst().get(id(last)), last))
                .toList();
    }

    private static Map<Long, ThreadEntry> index(ThreadDumpReport dump) {
        return dump.threads().stream()
                .filter(ThreadEntry::isJavaThread)
                .collect(toMap(StuckThreads::id, identity(), (first, second) -> first, LinkedHashMap::new));
    }

    private static boolean samePlace(ThreadEntry earlier, ThreadEntry last) {
        return earlier != null
                && earlier.state().equals(last.state())
                && Objects.equals(
                        earlier.topFrame().map(Frame::method), last.topFrame().map(Frame::method));
    }

    private static StuckThread stuck(ThreadEntry first, ThreadEntry last) {
        OptionalDouble growth =
                first.cpuMillis().isPresent() && last.cpuMillis().isPresent()
                        ? OptionalDouble.of(last.cpuMillis().getAsDouble()
                                - first.cpuMillis().getAsDouble())
                        : OptionalDouble.empty();
        return new StuckThread(
                last.name(),
                last.state().orElseThrow(),
                last.topFrame().orElseThrow().method(),
                growth);
    }

    private static long id(ThreadEntry thread) {
        return thread.javaId().orElseThrow();
    }
}
