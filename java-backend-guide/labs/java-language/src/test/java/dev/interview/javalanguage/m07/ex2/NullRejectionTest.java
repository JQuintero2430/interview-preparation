package dev.interview.javalanguage.m07.ex2;

import static dev.interview.javalanguage.m07.ex2.ExprFixtures.num;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.interview.javalanguage.m07.ex2.Expr.Add;
import dev.interview.javalanguage.m07.ex2.Expr.Mul;
import dev.interview.javalanguage.m07.ex2.Expr.Neg;
import dev.interview.javalanguage.m07.ex2.Expr.Var;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NullRejectionTest {

    // The NPE comes from Objects.requireNonNull(value, name), called by the named public method.
    private static void assertRejectedBy(ThrowingCallable call, String method, String parameter) {
        NullPointerException npe = catchThrowableOfType(NullPointerException.class, call);

        assertThat(npe).hasMessage(parameter);
        StackTraceElement[] frames = npe.getStackTrace();
        assertThat(frames[0].getClassName()).isEqualTo("java.util.Objects");
        assertThat(frames[0].getMethodName()).isEqualTo("requireNonNull");
        assertThat(frames[1].getMethodName()).isEqualTo(method);
    }

    @Test
    @DisplayName("Ex07.2 · (6) eval, simplify and show reject null with requireNonNull naming the parameter")
    void entryPointsRejectNull() {
        assertRejectedBy(() -> Evaluator.eval(null, Map.of()), "eval", "expr");
        assertRejectedBy(() -> Evaluator.eval(num(1), null), "eval", "env");
        assertRejectedBy(() -> Simplifier.simplify(null), "simplify", "expr");
        assertRejectedBy(() -> Printer.show(null), "show", "expr");
    }

    @Test
    @DisplayName("Ex07.2 · (6) the record constructors reject null components, so no tree can hold a null")
    void recordsRejectNull() {
        assertRejectedBy(() -> new Add(null, num(1)), "<init>", "left");
        assertRejectedBy(() -> new Mul(num(1), null), "<init>", "right");
        assertRejectedBy(() -> new Neg(null), "<init>", "operand");
        assertRejectedBy(() -> new Var(null), "<init>", "name");
    }

    @Test
    @DisplayName("Ex07.2 · (6) without the entry check, the switch's own null check fails with no message")
    void switchNullCheckHasNoMessage() throws NoSuchMethodException {
        Method evaluate = Evaluator.class.getDeclaredMethod("evaluate", Expr.class, Map.class);
        evaluate.setAccessible(true);

        InvocationTargetException wrapper =
                catchThrowableOfType(InvocationTargetException.class, () -> evaluate.invoke(null, null, Map.of()));

        assertThat(wrapper.getCause())
                .isExactlyInstanceOf(NullPointerException.class)
                .hasMessage(null);
        StackTraceElement[] frames = wrapper.getCause().getStackTrace();
        assertThat(frames[0].getMethodName()).isEqualTo("requireNonNull");
        assertThat(frames[1].getMethodName()).isEqualTo("evaluate");
    }
}
