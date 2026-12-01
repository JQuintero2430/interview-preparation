package dev.interview.javalanguage.m07.ex2;

import static dev.interview.javalanguage.m07.ex2.ExprFixtures.add;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.mul;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.neg;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.num;
import static dev.interview.javalanguage.m07.ex2.ExprFixtures.v;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PrinterTest {

    @Test
    @DisplayName("Ex07.2 · (5) show prints 1 + 2 * x, (1 + 2) * x and -(a + b)")
    void criterionExamples() {
        assertThat(Printer.show(add(num(1), mul(num(2), v("x"))))).isEqualTo("1 + 2 * x");
        assertThat(Printer.show(mul(add(num(1), num(2)), v("x")))).isEqualTo("(1 + 2) * x");
        assertThat(Printer.show(neg(add(v("a"), v("b"))))).isEqualTo("-(a + b)");
    }

    @Test
    @DisplayName("Ex07.2 · (5) left-grouped chains need no parentheses; a right operand of the same operator does")
    void associativity() {
        assertThat(Printer.show(add(add(v("a"), v("b")), v("c")))).isEqualTo("a + b + c");
        assertThat(Printer.show(add(v("a"), add(v("b"), v("c"))))).isEqualTo("a + (b + c)");
        assertThat(Printer.show(mul(mul(v("a"), v("b")), v("c")))).isEqualTo("a * b * c");
        assertThat(Printer.show(mul(v("a"), mul(v("b"), v("c"))))).isEqualTo("a * (b * c)");
        assertThat(Printer.show(add(mul(v("a"), v("b")), mul(v("c"), v("d"))))).isEqualTo("a * b + c * d");
        assertThat(Printer.show(mul(add(v("a"), v("b")), add(v("c"), v("d"))))).isEqualTo("(a + b) * (c + d)");
    }

    @Test
    @DisplayName("Ex07.2 · (5) negation binds tightest: -x * y, -(x * y), -(-x), and negative literals")
    void negation() {
        assertThat(Printer.show(mul(neg(v("x")), v("y")))).isEqualTo("-x * y");
        assertThat(Printer.show(neg(mul(v("x"), v("y"))))).isEqualTo("-(x * y)");
        assertThat(Printer.show(neg(neg(v("x"))))).isEqualTo("-(-x)");
        assertThat(Printer.show(mul(v("x"), num(-5)))).isEqualTo("x * -5");
        assertThat(Printer.show(neg(num(-5)))).isEqualTo("-(-5)");
        assertThat(Printer.show(add(v("x"), neg(v("y"))))).isEqualTo("x + -y");
    }
}
