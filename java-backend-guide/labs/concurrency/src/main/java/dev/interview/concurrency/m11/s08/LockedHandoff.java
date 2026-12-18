package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// The fix for RacyHandoff (M11 §8): the same two plain fields, now written and read only while holding one private
// monitor. The writer's unlock happens-before every later lock of the same monitor (JLS §17.4.5), so a reader whose
// lock comes after that unlock sees ready == true and, through program order and transitivity, data as well.
public final class LockedHandoff implements Handoff {

    private final Object lock = new Object();
    private int data; // guarded by lock
    private boolean ready; // guarded by lock

    @Override
    public void publish(int value) {
        int checked = Handoff.requireNonDefault(value);
        synchronized (lock) {
            data = checked;
            ready = true;
        } // unlock: the release end of the edge
    }

    @Override
    public OptionalInt poll() {
        synchronized (lock) { // lock: the acquire end of the edge
            return ready ? OptionalInt.of(data) : OptionalInt.empty();
        }
    }
}
