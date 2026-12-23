package dev.interview.concurrency.m12.s05;

import java.util.concurrent.atomic.AtomicReference;

// M12 §5: a top pointer that compares node identity only, so it cannot tell "the same node, still on top" from
// "the same node, popped, recycled and pushed again".
final class PlainTop<T> implements Top<T> {

    private final AtomicReference<RecyclingStack.Node<T>> top = new AtomicReference<>();

    @Override
    public Seen<T> read() {
        return new Seen<>(top.get(), 0);
    }

    @Override
    public boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop) {
        return top.compareAndSet(expected.node(), newTop);
    }
}
