package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicStampedReference;

// M12 §5: a top pointer that carries a version stamp, incremented by every successful change. A compare-and-set
// succeeds only if both the node and the stamp are unchanged, so a node that left and came back is rejected.
final class StampedTop<T> implements Top<T> {

    private final AtomicStampedReference<RecyclingStack.Node<T>> top = new AtomicStampedReference<>(null, 0);

    @Override
    public Seen<T> read() {
        int[] stamp = new int[1];
        RecyclingStack.Node<T> node = top.get(stamp); // reads node and stamp together, from one internal pair
        return new Seen<>(node, stamp[0]);
    }

    @Override
    public boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop) {
        return top.compareAndSet(expected.node(), newTop, expected.stamp(), expected.stamp() + 1);
    }
}
