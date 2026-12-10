package dev.interview.jvm.m09.ex1;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

// A summary of a G1 log written with -Xlog:gc and the default decorators (uptime,level,tags).
// elapsedSeconds is the largest uptime seen on any line: the stretch of the JVM's life the log covers.
public record GcLogSummary(
        Optional<String> collector,
        List<Pause> pauses,
        int concurrentLines,
        int unrecognizedLines,
        double elapsedSeconds) {

    public GcLogSummary {
        pauses = List.copyOf(pauses);
    }

    public static GcLogSummary parse(Stream<String> lines) {
        Reader reader = new Reader();
        lines.forEach(reader::accept);
        return reader.summary();
    }

    public int pauseCount() {
        return pauses.size();
    }

    public double totalPauseMillis() {
        return pauses.stream().mapToDouble(Pause::millis).sum();
    }

    public double maxPauseMillis() {
        return pauses.stream().mapToDouble(Pause::millis).max().orElse(0);
    }

    // Nearest-rank percentile: the smallest duration with at least 99% of the pauses at or below it.
    public double p99PauseMillis() {
        double[] sorted = pauses.stream().mapToDouble(Pause::millis).sorted().toArray();
        if (sorted.length == 0) {
            return 0;
        }
        int rank = (int) Math.ceil(0.99 * sorted.length);
        return sorted[rank - 1];
    }

    // Share of the elapsed time the application was stopped for these pauses (safepoint reach time excluded).
    public double gcOverhead() {
        return elapsedSeconds == 0 ? 0 : totalPauseMillis() / 1000 / elapsedSeconds;
    }

    // MB allocated per second of running time, from each pause's "after" to the next pause's "before".
    // Every pause counts, not only young ones: Remark and Cleanup also change the heap's used size.
    public double allocationRateMbPerSecond() {
        double allocatedMb = 0;
        double runningSeconds = 0;
        for (int i = 1; i < pauses.size(); i++) {
            Pause previous = pauses.get(i - 1);
            Pause next = pauses.get(i);
            allocatedMb += Math.max(0, next.beforeMb() - previous.afterMb());
            runningSeconds += Math.max(0, next.startSeconds() - previous.uptimeSeconds());
        }
        return runningSeconds == 0 ? 0 : allocatedMb / runningSeconds;
    }

    public List<Finding> findings() {
        return pauses.stream()
                .flatMap(pause -> Arrays.stream(FindingRule.values()).flatMap(rule -> rule.check(pause).stream()))
                .toList();
    }

    // Accumulates one line at a time; a line it cannot read is counted, never thrown.
    private static final class Reader {
        private Optional<String> collector = Optional.empty();
        private final List<Pause> pauses = new ArrayList<>();
        private int concurrentLines;
        private int unrecognizedLines;
        private double elapsedSeconds;

        void accept(String line) {
            GcLogLine.uptime(line).ifPresent(uptime -> elapsedSeconds = Math.max(elapsedSeconds, uptime));
            Optional<Pause> pause = GcLogLine.pause(line);
            if (pause.isPresent()) {
                pauses.add(pause.get());
            } else if (collector.isEmpty() && GcLogLine.collector(line).isPresent()) {
                collector = GcLogLine.collector(line);
            } else if (GcLogLine.isConcurrentPhase(line)) {
                concurrentLines++;
            } else {
                unrecognizedLines++;
            }
        }

        GcLogSummary summary() {
            return new GcLogSummary(collector, pauses, concurrentLines, unrecognizedLines, elapsedSeconds);
        }
    }
}
