package dev.interview.concurrency.m12.s09;

import java.util.Comparator;

// M12 §9: one entry of the DeadlineIndex. The id breaks ties, so two sessions due at the same millisecond are two
// different elements of the sorted set rather than one replacing the other.
public record Deadline(long dueAtMillis, String id) {

    public static final Comparator<Deadline> ORDER =
            Comparator.comparingLong(Deadline::dueAtMillis).thenComparing(Deadline::id);
}
