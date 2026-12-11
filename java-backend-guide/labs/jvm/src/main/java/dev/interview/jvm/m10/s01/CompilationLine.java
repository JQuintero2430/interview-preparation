package dev.interview.jvm.m10.s01;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// One line of -XX:+PrintCompilation output, in the format of HotSpot 25 CompileTask::print_impl:
// "<ms> <compile id> <5 attribute columns> <tier> <method> [@ <osr bci>] (<n> bytes|native) [<message>]".
// Example: "20    3       3       Probe::work (6 bytes)   made not entrant: not used"
public record CompilationLine(
        int compileId, Set<Attribute> attributes, int tier, String method, int osrBci, String message) {

    public static final int NO_TIER = -1;
    public static final int NO_OSR = -1;

    private static final Pattern LINE = Pattern.compile("^\\s*\\d+\\s+(\\d+) ([% ][s ][! ][b ][n ]) (?:([0-4]) )?\\s+"
            + "(\\S+)(?: @ (\\d+))? \\((?:\\d+ bytes|native)\\)\\s*(.*)$");

    // The five attribute columns, in the order HotSpot prints them.
    public enum Attribute {
        OSR('%'),
        SYNCHRONIZED('s'),
        EXCEPTION_HANDLER('!'),
        BLOCKING('b'),
        NATIVE('n');

        private final char symbol;

        Attribute(char symbol) {
            this.symbol = symbol;
        }

        static Set<Attribute> fromColumns(String columns) {
            Set<Attribute> present = EnumSet.noneOf(Attribute.class);
            for (Attribute attribute : values()) {
                if (columns.indexOf(attribute.symbol) >= 0) {
                    present.add(attribute);
                }
            }
            return present;
        }
    }

    public static Optional<CompilationLine> parse(String line) {
        Matcher matcher = LINE.matcher(line);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        return Optional.of(new CompilationLine(
                Integer.parseInt(matcher.group(1)),
                Attribute.fromColumns(matcher.group(2)),
                intOr(matcher.group(3), NO_TIER),
                matcher.group(4),
                intOr(matcher.group(5), NO_OSR),
                matcher.group(6)));
    }

    // The lines that name one method ("Class::method"), in the order the JVM printed them.
    public static List<CompilationLine> forMethod(List<String> output, String method) {
        return output.stream()
                .map(CompilationLine::parse)
                .flatMap(Optional::stream)
                .filter(line -> line.method().equals(method))
                .toList();
    }

    public boolean isOsr() {
        return attributes.contains(Attribute.OSR);
    }

    // A "made not entrant" line reports old code being retired, not a new compilation.
    public boolean madeNotEntrant() {
        return message.startsWith("made not entrant");
    }

    // The compiler gave up on this method at this tier (CompileBroker prints the reason).
    public boolean compileSkipped() {
        return message.startsWith("COMPILE SKIPPED");
    }

    // A line that installed new code: neither a retirement nor a failed attempt.
    public boolean installedCode() {
        return !madeNotEntrant() && !compileSkipped();
    }

    private static int intOr(String digits, int fallback) {
        return digits == null ? fallback : Integer.parseInt(digits);
    }
}
