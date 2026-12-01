package dev.interview.javalanguage.m07.outputs;

import java.lang.reflect.Field;

// Q07.25: what an old serialization library does at start-up, reduced to one call: deep reflection into a
// JDK class. Run in a child JVM with and without --add-opens, and as an executable JAR with Add-Opens.
public final class Q07_25 {

    private Q07_25() {}

    public static void main(String[] args) {
        System.out.println("elementData: " + probe("java.util.ArrayList", "elementData"));
        System.out.println("theUnsafe: " + probe("sun.misc.Unsafe", "theUnsafe"));
    }

    // Looks the class up by name, as libraries do, and reports the outcome instead of throwing.
    static String probe(String className, String fieldName) {
        try {
            Field field = Class.forName(className).getDeclaredField(fieldName);
            field.setAccessible(true);
            return "accessible";
        } catch (RuntimeException | ReflectiveOperationException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }
}
