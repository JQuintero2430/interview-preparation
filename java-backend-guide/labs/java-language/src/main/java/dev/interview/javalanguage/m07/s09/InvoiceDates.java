package dev.interview.javalanguage.m07.s09;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Objects;

// Business dates for invoices. "Today" is computed from an injected Clock in the customer's zone, never
// from the server's default zone, and dates travel as text through one immutable, thread-safe formatter.
public final class InvoiceDates {

    // uuuu is the proleptic year; with STRICT, 2026-02-30 is rejected instead of becoming 2026-02-28.
    private static final DateTimeFormatter ISSUE_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private final Clock clock;

    public InvoiceDates(Clock clock) {
        this.clock = Objects.requireNonNull(clock);
    }

    public LocalDate issueDate(ZoneId customerZone) {
        return LocalDate.now(clock.withZone(customerZone));
    }

    // Payment terms are a date-based Period: the cutoff stays at the same wall-clock time across DST changes.
    public ZonedDateTime dueAt(LocalDate issueDate, Period terms, LocalTime cutoff, ZoneId customerZone) {
        return issueDate.plus(terms).atTime(cutoff).atZone(customerZone);
    }

    public static String format(LocalDate date) {
        return ISSUE_DATE.format(date);
    }

    public static LocalDate parse(String text) {
        return LocalDate.parse(text, ISSUE_DATE);
    }
}
