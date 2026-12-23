package dev.interview.concurrency.m12.s05;

// M12 §5: the stack's top pointer. read() returns the current top node with a stamp (always 0 when the pointer keeps
// none); compareAndSet replaces the top only if it is still exactly what read() returned.
interface Top<T> {

    record Seen<T>(RecyclingStack.Node<T> node, int stamp) {}

    Seen<T> read();

    boolean compareAndSet(Seen<T> expected, RecyclingStack.Node<T> newTop);
}
