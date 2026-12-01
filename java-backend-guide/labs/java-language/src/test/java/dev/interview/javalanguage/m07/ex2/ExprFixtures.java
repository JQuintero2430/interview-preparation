package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;

// Short factories so a test reads like the expression it builds.
final class ExprFixtures {

    private ExprFixtures() {}

    static Expr num(long value) {
        return new Num(value);
    }

    static Expr v(String name) {
        return new Var(name);
    }

    static Expr add(Expr left, Expr right) {
        return new Add(left, right);
    }

    static Expr mul(Expr left, Expr right) {
        return new Mul(left, right);
    }

    static Expr neg(Expr operand) {
        return new Neg(operand);
    }
}
