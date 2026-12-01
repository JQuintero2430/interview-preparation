package dev.interview.javalanguage.m07.ex2;

import static dev.interview.javalanguage.m07.ex2.ExprFixtures.add;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.mul;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.neg;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.num;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.v;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SimplifierTest {

    @Test
    @DisplayName("Ex07.2 · (2) each rule fires with the constant on either side")
    void eachRule() {
        Expr x = v("x");

        assertThat(Simplifier.simplify(add(x, num(0)))).isEqualTo(x);
        assertThat(Simplifier.simplify(add(num(0), x))).isEqualTo(x);
        assertThat(Simplifier.simplify(mul(x, num(0)))).isEqualTo(num(0));
        assertThat(Simplifier.simplify(mul(num(0), x))).isEqualTo(num(0));
        assertThat(Simplifier.simplify(mul(x, num(1)))).isEqualTo(x);
        assertThat(Simplifier.simplify(mul(num(1), x))).isEqualTo(x);
        assertThat(Simplifier.simplify(neg(neg(x)))).isEqualTo(x);
    }

    @Test
    @DisplayName("Ex07.2 · (2) guards that fail leave the node alone: x + 1, x * 2, -x and constants are unchanged")
    void guardsThatFail() {
        List<Expr> unchanged =
                List.of(add(v("x"), num(1)), mul(v("x"), num(2)), neg(v("x")), num(0), v("x"), add(v("a"), v("b")));

        assertThat(unchanged)
                .allSatisfy(expr -> assertThat(Simplifier.simplify(expr)).isEqualTo(expr));
    }

    @Test
    @DisplayName("Ex07.2 · (2) rules apply at every depth and combine until nothing changes")
    void nestedToFixedPoint() {
        Expr x = v("x");
        // -(-((x + 0) * 1)) -> x
        assertThat(Simplifier.simplify(neg(neg(mul(add(x, num(0)), num(1)))))).isEqualTo(x);
        // (y * 0) + z -> 0 + z -> z: the outer rule fires only after the inner one has produced the 0
        assertThat(Simplifier.simplify(add(mul(v("y"), num(0)), v("z")))).isEqualTo(v("z"));
        // x * (1 + 0) -> x * 1 -> x
        assertThat(Simplifier.simplify(mul(x, add(num(1), num(0))))).isEqualTo(x);
        // -(-(-x)) -> -x, and 2 * -(-(a + 0)) -> 2 * a
        assertThat(Simplifier.simplify(neg(neg(neg(x))))).isEqualTo(neg(x));
        assertThat(Simplifier.simplify(mul(num(2), neg(neg(add(v("a"), num(0)))))))
                .isEqualTo(mul(num(2), v("a")));
    }

    @Test
    @DisplayName("Ex07.2 · (2) the result is a fixed point, and keeps the value wherever the original has one")
    void fixedPointAndSameValue() {
        Map<String, Long> env = Map.of("x", 7L, "y", -2L);
        List<Expr> samples = List.of(
                neg(neg(mul(add(v("x"), num(0)), num(1)))),
                add(mul(v("y"), num(1)), mul(num(0), v("x"))),
                mul(add(v("x"), v("y")), neg(neg(num(3)))),
                add(neg(neg(num(0))), mul(num(1), neg(v("y")))));

        assertThat(samples).allSatisfy(expr -> {
            Expr simplified = Simplifier.simplify(expr);
            assertThat(Simplifier.simplify(simplified)).isEqualTo(simplified);
            assertThat(Evaluator.eval(simplified, env)).isEqualTo(Evaluator.eval(expr, env));
        });
    }

    @Test
    @DisplayName(
            "Ex07.2 · (2) the rules can remove an error: y * 0 and -(-MIN_VALUE) fail to evaluate, their results do not")
    void simplificationCanRemoveAnError() {
        Expr unknownTimesZero = mul(v("y"), num(0));
        Expr doubleNegatedMin = neg(neg(num(Long.MIN_VALUE)));

        assertThatThrownBy(() -> Evaluator.eval(unknownTimesZero, Map.of())).isInstanceOf(EvaluationException.class);
        assertThat(Evaluator.eval(Simplifier.simplify(unknownTimesZero), Map.of()))
                .isZero();
        assertThatThrownBy(() -> Evaluator.eval(doubleNegatedMin, Map.of())).isInstanceOf(EvaluationException.class);
        assertThat(Evaluator.eval(Simplifier.simplify(doubleNegatedMin), Map.of()))
                .isEqualTo(Long.MIN_VALUE);
    }
}
