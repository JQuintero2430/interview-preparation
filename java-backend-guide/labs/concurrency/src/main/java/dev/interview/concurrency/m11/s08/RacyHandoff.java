package dev.interview.concurrency.m11.s08;

import java.util.OptionalInt;

// BROKEN on purpose (M11 §8): two plain fields written by one thread and read by another, with no happens-before edge
// between the write and the read. That is a data race (JLS §17.4.5). A reader that sees ready == true may still see
// data == 0, because nothing orders the two writes as another thread sees them; and a reader that keeps polling may
// never see ready change at all (JLS §17.3). LockedHandoff is the fix; §9 shows the volatile fix.
public final class RacyHandoff implements Handoff {

    private int data; // plain: no lock, no volatile
    private boolean ready; // plain: no lock, no volatile

    @Override
    public void publish(int value) {
        int checked = Handoff.requireNonDefault(value);
        data = checked;
        ready = true;
    }

    @Override
    public OptionalInt poll() {
        return ready ? OptionalInt.of(data) : OptionalInt.empty();
    }
}
