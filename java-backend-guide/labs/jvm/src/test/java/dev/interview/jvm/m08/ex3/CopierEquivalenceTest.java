package dev.interview.jvm.m08.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.interview.jvm.m08.ex3.CopyFixtures.Count;
import dev.interview.jvm.m08.ex3.CopyFixtures.CountForm;
import dev.interview.jvm.m08.ex3.CopyFixtures.Order;
import dev.interview.jvm.m08.ex3.CopyFixtures.OrderForm;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class CopierEquivalenceTest {

    private final PropertyCopier reflective = new ReflectiveCopier();
    private final PropertyCopier handles = new HandleCopier();

    static Stream<Order> orders() {
        return Stream.of(
                new Order("SKU-42", 3, 12_999L, "WINTER", true, "internal-7"),
                new Order(null, 0, Long.MIN_VALUE, null, false, null),
                new Order("", Integer.MAX_VALUE, Long.MAX_VALUE, "", true, ""));
    }

    @ParameterizedTest
    @MethodSource("orders")
    @DisplayName("Ex08.3 · (3) both copiers produce equal targets and equal reports")
    void sameTargetsAndReports(Order order) {
        CopyResult<OrderForm> viaReflection = reflective.copy(order, OrderForm.class);
        CopyResult<OrderForm> viaHandles = handles.copy(order, OrderForm.class);

        assertThat(viaHandles.target()).usingRecursiveComparison().isEqualTo(viaReflection.target());
        assertThat(viaHandles.report()).isEqualTo(viaReflection.report());
    }

    @Test
    @DisplayName("Ex08.3 · (3) a setter's exception reaches the caller unwrapped, the same from both copiers")
    void setterExceptionIsNotWrapped() {
        Throwable viaReflection = catchThrowable(() -> reflective.copy(new Count(0), CountForm.class));
        Throwable viaHandles = catchThrowable(() -> handles.copy(new Count(0), CountForm.class));

        assertThat(viaReflection)
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("count must be positive: 0");
        assertThat(viaHandles)
                .isExactlyInstanceOf(IllegalArgumentException.class)
                .hasMessage("count must be positive: 0");
    }
}
