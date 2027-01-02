package dev.interview.concurrency.m13.ex3;

import java.util.BitSet;

// Turns uploads that finish in any order into a safe resume point (Ex13.3). Chunks that finish ahead of a gap are
// remembered, one bit each, and the recorded progress moves only when the gap closes: with chunks 0, 2 and 3 done
// and 1 still uploading, the store says 0, so a restart uploads 1 again instead of skipping it. A chunk that fails
// for good keeps the gap open for the rest of the run.
final class ProgressTracker {

    private final ProgressStore store;
    private final BitSet doneAhead = new BitSet(); // bit i: chunk lastContiguous + 1 + i has been uploaded
    private long lastContiguous;

    ProgressTracker(ProgressStore store) {
        this.store = store;
        this.lastContiguous = store.lastContiguous();
    }

    synchronized long resumeFrom() {
        return lastContiguous + 1;
    }

    synchronized long lastContiguous() {
        return lastContiguous;
    }

    synchronized void uploaded(long index) {
        doneAhead.set(Math.toIntExact(index - (lastContiguous + 1)));
        int closed = doneAhead.nextClearBit(0); // how many chunks in a row, from the gap, are now done
        if (closed > 0) {
            lastContiguous += closed;
            BitSet rest = doneAhead.get(closed, doneAhead.length());
            doneAhead.clear();
            doneAhead.or(rest);
            store.save(lastContiguous); // under the lock: saves happen in order, one at a time
        }
    }
}
