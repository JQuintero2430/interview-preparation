package dev.interview.javalanguage.m07.ex1;

import java.time.Instant;
import java.util.Date;

// The only place in the solution that knows java.util.Date: old interfaces that still take or return
// a Date are adapted here, at the boundary, and the rest of the code sees Instant.
public final class LegacyDateAdapter {

    private LegacyDateAdapter() {}

    // Date holds milliseconds: an Instant with finer precision is truncated (Date.from's contract), and
    // one outside Date's range throws IllegalArgumentException.
    public static Date toDate(Instant instant) {
        return Date.from(instant);
    }

    public static Instant toInstant(Date date) {
        return date.toInstant();
    }
}
