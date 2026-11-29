package dev.interview.javalanguage.m07.s04;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// Unnamed variables (JEP 456): declarations the language requires but the code never reads.
public final class UnnamedVariables {

    private UnnamedVariables() {}

    public static int countParsable(List<String> values) {
        int parsable = 0;
        for (String value : values) {
            try {
                var _ = Integer.parseInt(value);
                parsable++;
            } catch (NumberFormatException _) {
                // not a number: skipped on purpose
            }
        }
        return parsable;
    }

    public static int size(Iterable<?> items) {
        int count = 0;
        for (var _ : items) {
            count++;
        }
        return count;
    }

    public static Map<String, Integer> zeroCounters(List<String> keys) {
        return keys.stream().collect(Collectors.toMap(Function.identity(), _ -> 0));
    }
}
