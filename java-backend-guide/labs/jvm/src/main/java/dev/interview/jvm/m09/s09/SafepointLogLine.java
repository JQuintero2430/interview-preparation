package dev.interview.jvm.m09.s09;

import java.util.Optional;
import java.util.regex.Pattern;

// One info-level line of -Xlog:safepoint (HotSpot 25, SafepointTracing::end in safepoint.cpp):
// Safepoint "<operation>", Time since last: <ns> ns, Reaching safepoint: <ns> ns, At safepoint: <ns> ns,
// Leaving safepoint: <ns> ns, Total: <ns> ns, Threads: <n> runnable, <n> total
public record SafepointLogLine(
        String operation,
        long sinceLastNanos,
        long reachingNanos,
        long atSafepointNanos,
        long leavingNanos,
        long totalNanos,
        int runnableThreads,
        int totalThreads) {

    private static final Pattern LINE = Pattern.compile("Safepoint \"(\\w+)\", Time since last: (\\d+) ns, "
            + "Reaching safepoint: (\\d+) ns, At safepoint: (\\d+) ns, Leaving safepoint: (\\d+) ns, "
            + "Total: (\\d+) ns, Threads: (\\d+) runnable, (\\d+) total$");

    public static Optional<SafepointLogLine> parse(String line) {
        var match = LINE.matcher(line);
        if (!match.find()) {
            return Optional.empty();
        }
        return Optional.of(new SafepointLogLine(
                match.group(1),
                Long.parseLong(match.group(2)),
                Long.parseLong(match.group(3)),
                Long.parseLong(match.group(4)),
                Long.parseLong(match.group(5)),
                Long.parseLong(match.group(6)),
                Integer.parseInt(match.group(7)),
                Integer.parseInt(match.group(8))));
    }

    // Time-to-safepoint as a share of the whole stop: near 1.0 means the threads, not the operation, made it long.
    public double reachingShare() {
        return totalNanos == 0 ? 0.0 : (double) reachingNanos / totalNanos;
    }
}
