package dev.interview.concurrency.m11.s09;

import dev.interview.concurrency.m11.s08.Handoff;
import java.util.OptionalInt;

// The volatile fix for §8's RacyHandoff (M11 §9): data stays a plain field and only the ready flag is volatile. The
// writer writes data, then the flag (a release); a reader that reads the flag as true (an acquire) sees data too,
// because the volatile write happens-before that read and program order links each side (JLS §17.4.5).
public final class VolatileHandoff implements Handoff {

    private int data; // plain: published by the volatile write that follows it
    private volatile boolean ready;

    @Override
    public void publish(int value) {
        data = Handoff.requireNonDefault(value);
        ready = true; // volatile write: everything this thread wrote before it travels with it
    }

    @Override
    public OptionalInt poll() {
        if (!ready) { // volatile read: the acquire end of the edge; it must come before the read of data
            return OptionalInt.empty();
        }
        return OptionalInt.of(data);
    }
}
