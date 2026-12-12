package dev.interview.jvm.m10.s05;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// One row of `jcmd <pid> GC.class_histogram` (or `jmap -histo`) in the HotSpot 25 format:
// "<rank>:  <instances>  <bytes>  <class name> [(<module>@<version>)]".
// Example: "   2:          1438         579208  [Ljava.lang.Object; (java.base@25.0.5.1)"
public record ClassHistogramRow(int rank, long instances, long bytes, String className, String module) {

    private static final Pattern ROW =
            Pattern.compile("^\\s*(\\d+):\\s+(\\d+)\\s+(\\d+)\\s+(\\S+)(?:\\s+\\((.+)\\))?$");

    public static Optional<ClassHistogramRow> parse(String line) {
        Matcher matcher = ROW.matcher(line);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String module = matcher.group(5) == null ? "" : matcher.group(5);
        return Optional.of(new ClassHistogramRow(
                Integer.parseInt(matcher.group(1)),
                Long.parseLong(matcher.group(2)),
                Long.parseLong(matcher.group(3)),
                matcher.group(4),
                module));
    }

    // Every row of a histogram; the pid line, header, separator and "Total" line are skipped.
    public static List<ClassHistogramRow> parseAll(List<String> output) {
        return output.stream()
                .map(ClassHistogramRow::parse)
                .flatMap(Optional::stream)
                .toList();
    }

    // The row of one class by its binary name ("pkg.Outer$Inner", "[B" for byte[]).
    public static Optional<ClassHistogramRow> find(List<String> output, String className) {
        return parseAll(output).stream()
                .filter(row -> row.className().equals(className))
                .findFirst();
    }

    // Shallow size of one instance: the histogram counts each object's own bytes, never what it references.
    public long bytesPerInstance() {
        return instances == 0 ? 0 : bytes / instances;
    }
}
