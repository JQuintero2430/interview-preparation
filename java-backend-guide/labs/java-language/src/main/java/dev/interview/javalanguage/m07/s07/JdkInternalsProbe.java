package dev.interview.javalanguage.m07.s07;

import java.lang.reflect.Field;
import java.lang.reflect.InaccessibleObjectException;

// Run in a child JVM with and without --add-opens java.base/java.lang=ALL-UNNAMED: prints whether
// class-path code may make String's private field "value" accessible.
public final class JdkInternalsProbe {

    private JdkInternalsProbe() {}

    public static void main(String[] args) throws NoSuchFieldException {
        Field value = String.class.getDeclaredField("value");
        try {
            value.setAccessible(true);
            System.out.println("opened");
        } catch (InaccessibleObjectException e) {
            System.out.println(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
