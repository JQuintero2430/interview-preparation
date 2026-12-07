package dev.interview.jvm.m09.s01;

import java.util.Arrays;
import java.util.NoSuchElementException;

// The same stack without the clearing line: every popped element stays reachable from the array until its slot is
// overwritten by a later push. Kept to contrast with ArrayStack.
public final class LeakyArrayStack<E> {

    private Object[] elements = new Object[8];
    private int size;

    public void push(E element) {
        if (size == elements.length) {
            elements = Arrays.copyOf(elements, size * 2);
        }
        elements[size++] = element;
    }

    @SuppressWarnings("unchecked")
    public E pop() {
        if (size == 0) {
            throw new NoSuchElementException("stack is empty");
        }
        return (E) elements[--size];
    }

    public int size() {
        return size;
    }
}
