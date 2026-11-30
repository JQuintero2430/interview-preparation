package dev.interview.javalanguage.m07.outputs;

// Module 07 Q07.09: a pattern variable exists only where the match is certain (flow scoping), it may shadow a
// field, it is assignable, and null never matches a top-level pattern.
public final class Q07_09 {

    static String label = "field";

    private Q07_09() {}

    static String describe(Object o) {
        if (o instanceof String label && label.length() > 3) {
            return "long text " + label;
        }
        return "other, label = " + label;
    }

    static int lengthOrZero(Object o) {
        if (!(o instanceof String text)) {
            return 0;
        }
        return text.length();
    }

    static String trimmed(Object o) {
        if (o instanceof String s) {
            s = s.strip();
            return "[" + s + "]";
        }
        return "[]";
    }

    static String sign(Object o) {
        return !(o instanceof Integer i) || i <= 0 ? "not a positive int" : "positive int " + i;
    }

    public static void main(String[] args) {
        System.out.println(describe("hello"));
        System.out.println(describe("hi"));
        System.out.println(describe(null));
        System.out.println(lengthOrZero("four") + " " + lengthOrZero(null));
        System.out.println(trimmed("  x  ") + trimmed(null));
        System.out.println(sign(5) + ", " + sign(-3) + ", " + sign("5"));
    }
}
