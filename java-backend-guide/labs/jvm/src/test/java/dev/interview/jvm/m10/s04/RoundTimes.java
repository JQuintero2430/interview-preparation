package dev.interview.jvm.m10.s04;

import java.util.List;

// Reads the "round <n> <nanos>" lines NaiveTimingProbe prints.
final class RoundTimes {

    private static final String PREFIX = "round ";

    private RoundTimes() {}

    static List<Long> parse(List<String> lines) {
        return lines.stream()
                .filter(line -> line.startsWith(PREFIX))
                .map(line -> Long.parseLong(line.substring(line.lastIndexOf(' ') + 1)))
                .toList();
    }
}
