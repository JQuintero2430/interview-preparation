package dev.interview.concurrency.m12.s05;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

// M12 §5: a Treiber stack (a lock-free stack whose only shared variable is the top pointer) that recycles its nodes
// through a free list, as an object pool would. Recycling is what exposes it to ABA: a node popped by one thread can
// come back as the top while another thread still holds a stale view of it. The top pointer is a Strategy (Top), so
// the same stack runs on a plain AtomicReference or on an AtomicStampedReference. pop() is split into readTop() and
// tryComplete() only so that a test can replay a slow thread's interleaving step by step.
public final class RecyclingStack<T> {

    static final class Node<T> {
        T value; // a real pool would clear it on release; the model keeps it so a replay shows what came back
        Node<T> next;
    }

    // What a pop saw before its compare-and-set: the top (with its stamp), the node below it, and the top's value.
    record PendingPop<T>(Top.Seen<T> seen, Node<T> below, T value) {}

    private final Top<T> top;
    private final ConcurrentLinkedDeque<Node<T>> free = new ConcurrentLinkedDeque<>();

    private RecyclingStack(Top<T> top) {
        this.top = top;
    }

    public static <T> RecyclingStack<T> withPlainTop() {
        return new RecyclingStack<>(new PlainTop<>());
    }

    public static <T> RecyclingStack<T> withStampedTop() {
        return new RecyclingStack<>(new StampedTop<>());
    }

    public void push(T value) {
        Node<T> node = reuseOrCreate();
        node.value = value;
        Top.Seen<T> seen;
        do {
            seen = top.read();
            node.next = seen.node();
        } while (!top.compareAndSet(seen, node));
    }

    // Returns null when the stack is empty.
    public T pop() {
        while (true) {
            PendingPop<T> pending = readTop();
            if (pending == null) {
                return null;
            }
            if (tryComplete(pending)) {
                return pending.value();
            }
        }
    }

    // Step 1 of pop: read the top, the node below it and the top's value. Returns null when the stack is empty.
    PendingPop<T> readTop() {
        Top.Seen<T> seen = top.read();
        Node<T> node = seen.node();
        return node == null ? null : new PendingPop<>(seen, node.next, node.value);
    }

    // Step 2 of pop: swing the top from what step 1 saw to the node below it; on success the node goes to the pool.
    boolean tryComplete(PendingPop<T> pending) {
        if (!top.compareAndSet(pending.seen(), pending.below())) {
            return false;
        }
        free.addLast(pending.seen().node());
        return true;
    }

    // The values from the top down, at most max of them (a corrupted stack can contain a cycle).
    List<T> contents(int max) {
        List<T> values = new ArrayList<>();
        for (Node<T> node = top.read().node(); node != null && values.size() < max; node = node.next) {
            values.add(node.value);
        }
        return values;
    }

    private Node<T> reuseOrCreate() {
        Node<T> recycled = free.pollFirst();
        return recycled != null ? recycled : new Node<>();
    }
}
