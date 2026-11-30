package dev.interview.javalanguage.m07.outputs;

// Module 07 Q07.05: fall-through belongs to the colon label form, not to statements, and an enum switch
// expression that names every constant needs no default.
public final class Q07_05 {

    enum Level {
        LOW,
        MEDIUM,
        HIGH
    }

    private Q07_05() {}

    static String statement(int code) {
        StringBuilder out = new StringBuilder();
        switch (code) {
            case 1:
                out.append("one ");
            case 2:
                out.append("two ");
                break;
            case 3:
                out.append("three ");
            default:
                out.append("other ");
        }
        return out.toString().trim();
    }

    static String arrow(int code) {
        return switch (code) {
            case 1, 2 -> "small";
            case 3 -> {
                String word = "th" + "ree";
                yield word.toUpperCase();
            }
            default -> "other";
        };
    }

    static String colonExpression(int code) {
        return switch (code) {
            case 1:
                System.out.print("[one] ");
            case 2:
                yield "low";
            default:
                yield "high";
        };
    }

    static int weight(Level level) {
        return switch (level) {
            case LOW -> 1;
            case MEDIUM -> 5;
            case HIGH -> 10;
        };
    }

    static int arrowStatement(Level level) {
        int score = -1;
        switch (level) {
            case LOW -> score = 1;
            case MEDIUM -> score = 5;
        }
        return score;
    }

    public static void main(String[] args) {
        System.out.println(statement(1));
        System.out.println(statement(3));
        System.out.println(statement(7));
        System.out.println(arrow(2) + " " + arrow(3) + " " + arrow(9));
        System.out.println(colonExpression(1));
        System.out.println(colonExpression(5));
        System.out.println(weight(Level.HIGH) + weight(Level.LOW));
        System.out.println(arrowStatement(Level.HIGH));
    }
}
