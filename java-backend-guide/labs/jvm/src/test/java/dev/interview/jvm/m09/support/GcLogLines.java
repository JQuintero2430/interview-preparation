package dev.interview.jvm.m09.support;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Matches the pause lines of a unified GC log (-Xlog:gc), with or without decorators, for example
// "[0.042s][info][gc] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 29M->7M(128M) 2.978ms".
// Created by SEC-M09-08 for later M09 tests; read-only afterwards. Exercise 09.1 writes its own parser.
public final class GcLogLines {

    private static final Pattern PAUSE =
            Pattern.compile("GC\\((\\d+)\\) (Pause .+?) (\\d+)M->(\\d+)M\\((\\d+)M\\) (\\d+\\.\\d+)ms$");
    private static final Pattern UPTIME = Pattern.compile("\\[(\\d+\\.\\d+)s]");

    private GcLogLines() {}

    // uptimeSeconds is -1 when the line has no uptime decorator.
    public record Pause(
            double uptimeSeconds,
            int gcId,
            String title,
            long beforeMb,
            long afterMb,
            long capacityMb,
            double millis) {}

    public static Optional<Pause> parse(String line) {
        Matcher pause = PAUSE.matcher(line);
        if (!pause.find()) {
            return Optional.empty();
        }
        return Optional.of(new Pause(
                uptime(line),
                Integer.parseInt(pause.group(1)),
                pause.group(2),
                Long.parseLong(pause.group(3)),
                Long.parseLong(pause.group(4)),
                Long.parseLong(pause.group(5)),
                Double.parseDouble(pause.group(6))));
    }

    public static List<Pause> pauses(List<String> lines) {
        return lines.stream().map(GcLogLines::parse).flatMap(Optional::stream).toList();
    }

    private static double uptime(String line) {
        Matcher uptime = UPTIME.matcher(line);
        return uptime.find() ? Double.parseDouble(uptime.group(1)) : -1;
    }
}
