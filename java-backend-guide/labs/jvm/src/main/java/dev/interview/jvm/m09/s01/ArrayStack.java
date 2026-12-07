package dev.interview.jvm.m09.s01;

import java.util.Arrays;
import java.util.NoSuchElementException;

// An array-backed stack that clears the slot it pops, as ArrayList.fastRemove does with es[size = newSize] = null.
public final class ArrayStack<E> {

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
        E element = (E) elements[--size];
        elements[size] = null; // the array would otherwise keep the popped element reachable
        return element;
    }

    public int size() {
        return size;
    }
}
