package dev.interview.concurrency.m11.s12;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

// The fix (M11 §12): DateTimeFormatter is immutable and thread-safe (its Javadoc), so one shared instance is correct,
// and LocalDate, the result, is immutable too.
public final class DayParser {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

    private DayParser() {}

    public static LocalDate parse(String text) {
        return LocalDate.parse(text, DAY);
    }
}
