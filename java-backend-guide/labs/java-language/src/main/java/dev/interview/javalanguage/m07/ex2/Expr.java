package dev.interview.javalanguage.m07.ex2;

import java.util.Objects;

// An arithmetic expression as an algebraic data type: the sealed interface is the sum ("one of these five"),
// each record a product ("these fields"). The permits list is the closed set every switch below must cover.
public sealed interface Expr permits Expr.Num, Expr.Var, Expr.Add, Expr.Mul, Expr.Neg {

    record Num(long value) implements Expr {}

    record Var(String name) implements Expr {
        public Var {
            Objects.requireNonNull(name, "name");
        }
    }

    record Add(Expr left, Expr right) implements Expr {
        public Add {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Mul(Expr left, Expr right) implements Expr {
        public Mul {
            Objects.requireNonNull(left, "left");
            Objects.requireNonNull(right, "right");
        }
    }

    record Neg(Expr operand) implements Expr {
        public Neg {
            Objects.requireNonNull(operand, "operand");
        }
    }
}
