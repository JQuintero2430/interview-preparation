package dev.interview.javalanguage.m07.ex1;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.zone.ZoneOffsetTransition;
import java.util.Objects;

// Billing dates in one configured zone. "Now" comes from the injected Clock and the zone from the
// constructor, never from the JVM defaults; every value is immutable, so one instance serves every thread.
public final class BillingCalendar {

    // uuuu is the proleptic year; STRICT rejects 2026-02-30 instead of turning it into 2026-02-28.
    private static final DateTimeFormatter BILLING_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    private final Clock clock;
    private final ZoneId zone;

    public BillingCalendar(Clock clock, ZoneId zone) {
        this.clock = Objects.requireNonNull(clock);
        this.zone = Objects.requireNonNull(zone);
    }

    public LocalDate nextPeriodEnd(LocalDate start) {
        return periodEnd(start, 1);
    }

    // The n-th period end, always counted from the anchor: plusMonths clamps (Jan 31 -> Feb 28),
    // and counting from the anchor lets March 31 come back instead of sticking at the 28th.
    public LocalDate periodEnd(LocalDate anchor, int period) {
        return anchor.plusMonths(period);
    }

    // The first run strictly after the clock's instant, at the local time `at` in the configured zone.
    public Instant nextRun(LocalTime at) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, zone);
        Instant run = runOn(today, at);
        return run.isAfter(now) ? run : runOn(today.plusDays(1), at);
    }

    // A local time in a gap does not exist: run at the first valid instant after it (the transition).
    // A local time in an overlap exists twice: run once, at the earlier offset.
    private Instant runOn(LocalDate date, LocalTime at) {
        LocalDateTime local = date.atTime(at);
        ZoneOffsetTransition transition = zone.getRules().getTransition(local);
        if (transition != null && transition.isGap()) {
            return transition.getInstant();
        }
        return local.atZone(zone).withEarlierOffsetAtOverlap().toInstant();
    }

    public static String format(LocalDate date) {
        return BILLING_DATE.format(date);
    }

    public static LocalDate parse(String text) {
        return LocalDate.parse(text, BILLING_DATE);
    }
}
