package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Objects;

// Algebraic simplification: x + 0 -> x, x * 0 -> 0, x * 1 -> x, -(-x) -> x (each with the constant on either
// side of + and *), repeated until a pass changes nothing. Equality is the records' structural equals.
public final class Simplifier {

    private static final Num ZERO = new Num(0);

    private Simplifier() {}

    public static Expr simplify(Expr expr) {
        Objects.requireNonNull(expr, "expr");
        Expr current = expr;
        Expr next = pass(current);
        while (!next.equals(current)) {
            current = next;
            next = pass(current);
        }
        return next;
    }

    // One bottom-up pass: simplify the children, rebuild the node, then try the rules on the new node.
    private static Expr pass(Expr expr) {
        return switch (expr) {
            case Num num -> num;
            case Var variable -> variable;
            case Add(var left, var right) -> rewrite(new Add(pass(left), pass(right)));
            case Mul(var left, var right) -> rewrite(new Mul(pass(left), pass(right)));
            case Neg(var operand) -> rewrite(new Neg(pass(operand)));
        };
    }

    // Guarded nested record patterns first, in any order among themselves (a guard dominates nothing); the last
    // label names the five kinds instead of being a default, so a sixth kind still fails to compile here.
    private static Expr rewrite(Expr expr) {
        return switch (expr) {
            case Add(var left, Num(var value)) when value == 0 -> left;
            case Add(Num(var value), var right) when value == 0 -> right;
            case Mul(var _, Num(var value)) when value == 0 -> ZERO;
            case Mul(Num(var value), var _) when value == 0 -> ZERO;
            case Mul(var left, Num(var value)) when value == 1 -> left;
            case Mul(Num(var value), var right) when value == 1 -> right;
            case Neg(Neg(var inner)) -> inner;
            case Num _, Var _, Add _, Mul _, Neg _ -> expr;
        };
    }
}
