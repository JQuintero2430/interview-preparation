package dev.interview.javalanguage.m07.ex2;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Num;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongBinaryOperator;

// Evaluates an expression over long values with exact arithmetic: an overflow is an error, never a wrapped result.
public final class Evaluator {

    private Evaluator() {}

    public static long eval(Expr expr, Map<String, Long> env) {
        Objects.requireNonNull(expr, "expr");
        Objects.requireNonNull(env, "env");
        return evaluate(expr, env);
    }

    // No default: adding a sixth record to Expr makes this switch a compile error (not.exhaustive).
    private static long evaluate(Expr expr, Map<String, Long> env) {
        return switch (expr) {
            case Num(var value) -> value;
            case Var(var name) -> lookup(name, env);
            case Add(var left, var right) -> exact(expr, Math::addExact, evaluate(left, env), evaluate(right, env));
            case Mul(var left, var right) ->
                exact(expr, Math::multiplyExact, evaluate(left, env), evaluate(right, env));
            // -x is 0 - x, which overflows exactly when x is Long.MIN_VALUE, as Math.negateExact does.
            case Neg(var operand) -> exact(expr, Math::subtractExact, 0, evaluate(operand, env));
        };
    }

    private static long lookup(String name, Map<String, Long> env) {
        Long value = env.get(name);
        if (value == null) {
            throw EvaluationException.unknownVariable(name);
        }
        return value;
    }

    private static long exact(Expr at, LongBinaryOperator operation, long left, long right) {
        try {
            return operation.applyAsLong(left, right);
        } catch (ArithmeticException overflow) {
            throw EvaluationException.overflow(at, overflow);
        }
    }
}
