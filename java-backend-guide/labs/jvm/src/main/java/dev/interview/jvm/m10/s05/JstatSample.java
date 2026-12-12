package dev.interview.jvm.m10.s05;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

// One sample line of `jstat -<option> <pid> <interval> <count>`, keyed by the header's column names.
// The man page warns that the format may change between releases, so parse by column name, never by position.
public record JstatSample(Map<String, String> values) {

    private static final String ABSENT = "-";

    public static List<JstatSample> parse(List<String> output) {
        if (output.isEmpty()) {
            return List.of();
        }
        String[] header = fields(output.getFirst());
        return output.stream()
                .skip(1)
                .filter(line -> !line.isBlank())
                .map(line -> of(header, fields(line)))
                .toList();
    }

    public List<String> columns() {
        return List.copyOf(values.keySet());
    }

    public String value(String column) {
        return values.get(column);
    }

    // A percentage column (S0, S1, E, O, M, CCS); empty when the collector has no such space ("-").
    public OptionalDouble utilization(String column) {
        String value = values.get(column);
        return value == null || value.equals(ABSENT)
                ? OptionalDouble.empty()
                : OptionalDouble.of(Double.parseDouble(value));
    }

    private static JstatSample of(String[] header, String[] line) {
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(header.length, line.length); i++) {
            values.put(header[i], line[i]);
        }
        return new JstatSample(values);
    }

    private static String[] fields(String line) {
        return Arrays.stream(line.trim().split("\\s+")).toArray(String[]::new);
    }
}
