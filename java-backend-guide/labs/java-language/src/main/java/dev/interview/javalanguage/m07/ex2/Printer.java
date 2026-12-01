package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Objects;

// Prints an expression with the fewest parentheses that keep its tree: an operand is wrapped only when it binds
// more loosely than its position needs. + and * group to the left, so a right operand of the same operator is
// wrapped: a + (b + c) stays different from (a + b) + c, which matters with overflow checks.
public final class Printer {

    private static final int SUM = 1;
    private static final int PRODUCT = 2;
    private static final int UNARY = 3;
    private static final int ATOM = 4;

    private Printer() {}

    public static String show(Expr expr) {
        Objects.requireNonNull(expr, "expr");
        return render(expr);
    }

    private static String render(Expr expr) {
        return switch (expr) {
            case Num(var value) -> Long.toString(value);
            case Var(var name) -> name;
            case Add(var left, var right) -> operand(left, SUM) + " + " + operand(right, PRODUCT);
            case Mul(var left, var right) -> operand(left, PRODUCT) + " * " + operand(right, UNARY);
            case Neg(var inner) -> "-" + operand(inner, ATOM);
        };
    }

    private static String operand(Expr expr, int needed) {
        String text = render(expr);
        return precedence(expr) >= needed ? text : "(" + text + ")";
    }

    // A negative literal prints with a leading minus, so it binds like a negation, not like an atom.
    private static int precedence(Expr expr) {
        return switch (expr) {
            case Add _ -> SUM;
            case Mul _ -> PRODUCT;
            case Neg _ -> UNARY;
            case Num(var value) when value < 0 -> UNARY;
            case Num _, Var _ -> ATOM;
        };
    }
}
