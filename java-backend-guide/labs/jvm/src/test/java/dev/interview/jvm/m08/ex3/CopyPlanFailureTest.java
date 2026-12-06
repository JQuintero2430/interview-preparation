package dev.interview.jvm.m08.ex3;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.jvm.m08.ex3.CopyFixtures.BoxedCount;
import dev.interview.jvm.m08.ex3.CopyFixtures.Count;
import dev.interview.jvm.m08.ex3.CopyFixtures.CountForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.NoDefaultConstructorForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.OrderForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.OverloadedForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.TextQuantity;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CopyPlanFailureTest {

    static Stream<PropertyCopier> copiers() {
        return Stream.of(new ReflectiveCopier(), new HandleCopier());
    }

    @Test
    @DisplayName(
            "Ex08.3 · (4) a String component into an Integer setter fails when the plan is built, naming both members")
    void mismatchFailsAtPlanTime() {
        // No TextQuantity instance exists: the failure comes from the types alone.
        assertThatThrownBy(() -> new HandleCopier().plan(TextQuantity.class, OrderForm.class))
                .isExactlyInstanceOf(CopyPlanException.class)
                .hasMessage("cannot copy TextQuantity.quantity (java.lang.String) into"
                        + " OrderForm.setQuantity(java.lang.Integer)");
    }

    @ParameterizedTest
    @MethodSource("copiers")
    @DisplayName("Ex08.3 · (4) both copiers reject the mismatch before creating the target")
    void bothCopiersRejectTheMismatch(PropertyCopier copier) {
        assertThatThrownBy(() -> copier.copy(new TextQuantity("three"), OrderForm.class))
                .isExactlyInstanceOf(CopyPlanException.class)
                .hasMessageContaining("TextQuantity.quantity");
    }

    @ParameterizedTest
    @MethodSource("copiers")
    @DisplayName("Ex08.3 · (4) a boxed component into a primitive setter is rejected at plan time, not left to a null")
    void boxedIntoPrimitiveIsRejected(PropertyCopier copier) {
        assertThatThrownBy(() -> copier.copy(new BoxedCount(5), CountForm.class))
                .isExactlyInstanceOf(CopyPlanException.class)
                .hasMessage("cannot copy BoxedCount.count (java.lang.Integer) into CountForm.setCount(int)");
    }

    @ParameterizedTest
    @MethodSource("copiers")
    @DisplayName("Ex08.3 · (4) an overloaded setter or a missing no-arg constructor is rejected at plan time")
    void ambiguousOrUnconstructibleTargetIsRejected(PropertyCopier copier) {
        assertThatThrownBy(() -> copier.copy(new Count(1), OverloadedForm.class))
                .isExactlyInstanceOf(CopyPlanException.class)
                .hasMessage("cannot copy Count.count: OverloadedForm.setCount is overloaded");
        assertThatThrownBy(() -> copier.copy(new Count(1), NoDefaultConstructorForm.class))
                .isExactlyInstanceOf(CopyPlanException.class)
                .hasMessage("NoDefaultConstructorForm has no public no-arg constructor");
    }
}
