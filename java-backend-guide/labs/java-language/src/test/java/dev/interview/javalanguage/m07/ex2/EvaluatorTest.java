package dev.interview.javalanguage.m07.ex2;

import static dev.interview.javalanguage.m07.ex2.ExprFixtures.add;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.mul;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.neg;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.num;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.v;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvaluatorTest {

    private static final Map<String, Long> ENV = Map.of("x", 4L, "a", 10L, "b", -3L);

    @Test
    @DisplayName("Ex07.2 · (1) eval computes sums, products and negations over the environment")
    void evaluates() {
        assertThat(Evaluator.eval(add(num(1), mul(num(2), v("x"))), ENV)).isEqualTo(9L);
        assertThat(Evaluator.eval(mul(add(num(1), num(2)), v("x")), ENV)).isEqualTo(12L);
        assertThat(Evaluator.eval(neg(add(v("a"), v("b"))), ENV)).isEqualTo(-7L);
        assertThat(Evaluator.eval(neg(num(Long.MAX_VALUE)), Map.of())).isEqualTo(-Long.MAX_VALUE);
        assertThat(Evaluator.eval(add(num(Long.MAX_VALUE), num(Long.MIN_VALUE)), Map.of()))
                .isEqualTo(-1L);
    }

    @Test
    @DisplayName(
            "Ex07.2 · (1) an overflow in +, * or unary - is an EvaluationException with the ArithmeticException as cause")
    void overflowBecomesDomainException() {
        assertThatThrownBy(() -> Evaluator.eval(add(num(Long.MAX_VALUE), num(1)), Map.of()))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("long overflow in 9223372036854775807 + 1")
                .cause()
                .isExactlyInstanceOf(ArithmeticException.class)
                .hasMessage("long overflow");
        assertThatThrownBy(() -> Evaluator.eval(mul(v("x"), num(Long.MAX_VALUE / 2)), ENV))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("long overflow in x * 4611686018427387903")
                .hasCauseExactlyInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> Evaluator.eval(neg(num(Long.MIN_VALUE)), Map.of()))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("long overflow in -(-9223372036854775808)")
                .hasCauseExactlyInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("Ex07.2 · (1) the exception names the innermost operation that overflowed, not the whole expression")
    void overflowNamesTheInnermostOperation() {
        Expr inner = mul(num(Long.MAX_VALUE), num(2));

        assertThatThrownBy(() -> Evaluator.eval(add(num(1), inner), Map.of()))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("long overflow in 9223372036854775807 * 2");
    }

    @Test
    @DisplayName("Ex07.2 · (4) an unknown variable throws EvaluationException naming it, wherever it is in the tree")
    void unknownVariable() {
        assertThatThrownBy(() -> Evaluator.eval(v("rate"), Map.of()))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("unknown variable 'rate'")
                .hasNoCause();
        assertThatThrownBy(() -> Evaluator.eval(add(v("x"), neg(mul(num(2), v("y")))), ENV))
                .isExactlyInstanceOf(EvaluationException.class)
                .hasMessage("unknown variable 'y'");
    }
}
