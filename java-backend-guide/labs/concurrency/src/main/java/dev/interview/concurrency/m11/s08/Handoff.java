package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// One value handed from a writer thread to a reader thread (M11 §8): the writer calls publish once, readers poll until
// a value is present. RacyHandoff and LockedHandoff implement it with the same two fields, without and with a
// happens-before edge between the writer and the reader.
public interface Handoff {

    // Publishes value. 0 is refused because it is the default value every thread may see (JLS §17.4.4), so a reader
    // that got 0 could not tell "the default" from "the value".
    void publish(int value);

    // The published value, or empty while this thread does not see the ready flag set.
    OptionalInt poll();

    static int requireNonDefault(int value) {
        if (value == 0) {
            throw new IllegalArgumentException("0 is the default value of an int field; publish a non-zero value");
        }
        return value;
    }
}
