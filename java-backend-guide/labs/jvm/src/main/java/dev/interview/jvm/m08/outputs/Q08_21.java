package dev.interview.jvm.m08.outputs;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

// Q08.21 (Difference · Output): one method with one call of each kind. The test reads this class's bytecode and lists
// the invoke instruction that each call in calls() compiled to.
public final class Q08_21 {

    private final ArrayList<String> names = new ArrayList<>();
    private final List<String> view = names;

    public String calls() {
        Q08_21 other = new Q08_21();
        int onClass = names.size();
        int onInterface = view.size();
        int fromPrivate = step();
        String fromStatic = String.valueOf(onClass);
        Supplier<String> reference = this::toString;
        String fromSuper = super.toString();
        return fromStatic + reference.get() + fromSuper + onInterface + fromPrivate + other.hashCode();
    }

    private int step() {
        return 1;
    }
}
