package dev.interview.jvm.m09.ex1;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Reads single lines of -Xlog:gc output with the uptime decorator, for example
// "[0.183s][info][gc] GC(11) Pause Young (Prepare Mixed) (G1 Evacuation Pause) 107M->77M(128M) 1.747ms".
final class GcLogLine {

    private static final Pattern UPTIME = Pattern.compile("\\[(\\d+(?:\\.\\d+)?)s]");
    private static final Pattern COLLECTOR = Pattern.compile("(?:^|] )Using (\\S+)$");
    private static final Pattern CONCURRENT = Pattern.compile("GC\\(\\d+\\) Concurrent ");
    private static final Pattern PAUSE = Pattern.compile(
            "GC\\((\\d+)\\) Pause (Young \\([^)]+\\)|Remark|Cleanup|Full)(.*?) (\\d+)M->(\\d+)M\\((\\d+)M\\) (\\d+\\.\\d+)ms$");
    // What follows the title: nothing, or "(cause)", optionally followed by "(Evacuation Failure: reason)".
    // The lazy cause group lets a cause that itself contains parentheses, "System.gc()", match whole.
    private static final Pattern CAUSE = Pattern.compile("^ \\((.*?)\\)(?: \\(Evacuation Failure: (.+)\\))?$");

    private GcLogLine() {}

    static OptionalDouble uptime(String line) {
        Matcher m = UPTIME.matcher(line);
        return m.find() ? OptionalDouble.of(Double.parseDouble(m.group(1))) : OptionalDouble.empty();
    }

    static Optional<String> collector(String line) {
        Matcher m = COLLECTOR.matcher(line);
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    static boolean isConcurrentPhase(String line) {
        return CONCURRENT.matcher(line).find();
    }

    // Empty when the line is not a complete pause line: no uptime, an unknown title, or a cause part that
    // does not have the expected shape.
    static Optional<Pause> pause(String line) {
        Matcher m = PAUSE.matcher(line);
        OptionalDouble uptime = uptime(line);
        if (!m.find() || uptime.isEmpty()) {
            return Optional.empty();
        }
        Optional<PauseKind> kind = PauseKind.fromTitle(m.group(2));
        Optional<Matcher> cause = causeOf(m.group(3));
        if (kind.isEmpty() || cause.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Pause(
                Integer.parseInt(m.group(1)),
                kind.get(),
                cause.get().group(1),
                Optional.ofNullable(cause.get().group(2)),
                uptime.getAsDouble(),
                Long.parseLong(m.group(4)),
                Long.parseLong(m.group(5)),
                Long.parseLong(m.group(6)),
                Double.parseDouble(m.group(7))));
    }

    // Remark and Cleanup print no cause; the empty matcher then reports an empty cause and no failure.
    private static Optional<Matcher> causeOf(String rest) {
        Matcher m = CAUSE.matcher(rest.isEmpty() ? " ()" : rest);
        return m.matches() ? Optional.of(m) : Optional.empty();
    }
}
