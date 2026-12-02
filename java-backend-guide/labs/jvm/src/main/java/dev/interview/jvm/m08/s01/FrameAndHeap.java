package dev.interview.jvm.m08.s01;

import java.util.ArrayList;
import java.util.List;

// Where variables live: the parameter and the local `names` are slots in the frame of collect(), which is popped
// when collect() returns; the ArrayList they point at is on the heap and lives on while a caller still refers to it.
public final class FrameAndHeap {

    private int calls; // an instance field: stored inside this object, on the heap, with a default value of 0

    public List<String> collect(String first, String second) {
        calls++;
        List<String> names = new ArrayList<>();
        names.add(first);
        names.add(second);
        return names;
    }

    public int calls() {
        return calls;
    }
}
