package dev.interview.javalanguage.m07.outputs;

// Module 07 Q07.11: the first label that applies wins, a false guard moves on to the next label, default never
// takes null, and a guarded label dominates nothing.
public final class Q07_11 {

    private Q07_11() {}

    static String classify(Object o) {
        return switch (o) {
            case null -> "null";
            case String s when s.isEmpty() -> "empty string";
            case String s -> "string of " + s.length();
            case CharSequence cs -> "char sequence of " + cs.length();
            case Integer i when i > 10 -> "big int";
            case Integer i -> "int " + i;
            default -> "other " + o.getClass().getSimpleName();
        };
    }

    static String bucket(Integer n) {
        return switch (n) {
            case 0 -> "zero";
            case Integer i when i < 0 -> "negative";
            case Integer i -> "positive " + i;
        };
    }

    public static void main(String[] args) {
        Object[] inputs = {null, "", "abc", new StringBuilder("xy"), 42, 7, 3.5, 'c'};
        for (Object input : inputs) {
            System.out.println(classify(input));
        }
        System.out.println(bucket(0) + ", " + bucket(-5) + ", " + bucket(5));
        try {
            bucket(null);
        } catch (NullPointerException e) {
            System.out.println("bucket(null): " + e.getClass().getSimpleName() + ", message " + e.getMessage());
        }
    }
}
