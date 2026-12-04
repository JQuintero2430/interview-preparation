package dev.interview.jvm.m08.s06;

// Two small methods whose bytecode §6 walks through: the operand stack, the local variable slots, and a long that
// takes two slots.
public final class StackMachine {

    private StackMachine() {}

    public static int perimeter(int width, int height) {
        int sum = width + height;
        return sum * 2;
    }

    public static long scaled(long value, int factor) {
        long result = value * factor;
        return result;
    }
}
