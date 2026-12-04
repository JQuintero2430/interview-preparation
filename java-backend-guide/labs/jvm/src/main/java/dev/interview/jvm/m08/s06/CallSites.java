package dev.interview.jvm.m08.s06;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

// One method per kind of call site. The tests read this class's compiled bytes and check which invoke
// instruction javac emitted for each call (JVMS §6.5).
public class CallSites extends CallSitesBase {

    public static CallSites create() {
        return new CallSites(); // constructor
    }

    public String staticCall(int value) {
        return String.valueOf(value); // static method
    }

    public int privateCall() {
        return secret(); // private method of the same class
    }

    public int virtualCall(ArrayList<String> items) {
        return items.size(); // through a class type
    }

    public int interfaceCall(List<String> items) {
        return items.size(); // through an interface type
    }

    public String superCall() {
        return super.describe(); // the superclass's version, not the override
    }

    @Override
    public String describe() {
        return "call sites";
    }

    public Supplier<Integer> parser(String text) {
        return () -> Integer.parseInt(text); // lambda
    }

    public String concat(String name, int count) {
        return name + "=" + count; // string concatenation
    }

    public int sizeOf(Object value) {
        return switch (value) { // pattern switch
            case Integer i -> i;
            case String s -> s.length();
            default -> 0;
        };
    }

    private int secret() {
        return 7;
    }
}
