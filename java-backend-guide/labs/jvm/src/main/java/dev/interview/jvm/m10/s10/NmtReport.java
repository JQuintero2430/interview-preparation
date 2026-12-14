package dev.interview.jvm.m10.s10;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// What `jcmd <pid> VM.native_memory summary` (or `summary.diff`) printed, as numbers: the total and one Amount per
// category, in KB (the default scale). A diff line carries the change since the baseline after each value
// ("committed=200149KB +65694KB"); a summary has none, so its deltas are 0. A JVM started without
// -XX:NativeMemoryTracking answers "Native memory tracking is not enabled", which parses as a disabled report.
public record NmtReport(boolean enabled, Amount total, Map<String, Amount> categories) {

    public static final String JAVA_HEAP = "Java Heap";

    private static final String DISABLED = "Native memory tracking is not enabled";
    private static final String AMOUNT = "reserved=(\\d+)KB(?: ([+-]\\d+)KB)?, committed=(\\d+)KB(?: ([+-]\\d+)KB)?";
    private static final Pattern TOTAL = Pattern.compile("^Total: " + AMOUNT);
    private static final Pattern CATEGORY = Pattern.compile("^-\\s+(.+?) \\(" + AMOUNT);

    public record Amount(long reservedKb, long reservedDeltaKb, long committedKb, long committedDeltaKb) {}

    public static NmtReport parse(List<String> lines) {
        if (lines.stream().anyMatch(line -> line.contains(DISABLED))) {
            return new NmtReport(false, new Amount(0, 0, 0, 0), Map.of());
        }
        Amount total = lines.stream()
                .map(TOTAL::matcher)
                .filter(Matcher::find)
                .findFirst()
                .map(matcher -> amount(matcher, 1))
                .orElseThrow(() -> new IllegalArgumentException("no 'Total:' line in " + lines));
        Map<String, Amount> categories = new LinkedHashMap<>();
        for (String line : lines) {
            Matcher matcher = CATEGORY.matcher(line);
            if (matcher.find()) {
                categories.put(matcher.group(1), amount(matcher, 2));
            }
        }
        return new NmtReport(true, total, Map.copyOf(categories));
    }

    public Optional<Amount> category(String name) {
        return Optional.ofNullable(categories.get(name));
    }

    // Everything the JVM committed outside the Java heap: the part of the container budget that -Xmx does not set.
    public long nonHeapCommittedKb() {
        long heap = category(JAVA_HEAP).map(Amount::committedKb).orElse(0L);
        return total.committedKb() - heap;
    }

    private static Amount amount(Matcher matcher, int first) {
        return new Amount(
                number(matcher.group(first)),
                number(matcher.group(first + 1)),
                number(matcher.group(first + 2)),
                number(matcher.group(first + 3)));
    }

    private static long number(String digits) {
        return digits == null ? 0 : Long.parseLong(digits);
    }
}
