package dev.interview.jvm.m08.ex3;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m08.ex3.CopyFixtures.Order;
import dev.interview.jvm.m08.ex3.CopyFixtures.OrderForm;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReflectiveCopierTest {

    private final PropertyCopier copier = new ReflectiveCopier();

    @Test
    @DisplayName("Ex08.3 · (1) components reach the setters of the same name, with boxing and supertypes")
    void copiesMatchingComponents() {
        Order order = new Order("SKU-42", 3, 12_999L, "WINTER", true, "internal-7");

        CopyResult<OrderForm> result = copier.copy(order, OrderForm.class);

        OrderForm form = result.target();
        assertThat(form.getSku()).isEqualTo("SKU-42");
        assertThat(form.getQuantity()).isEqualTo(3);
        assertThat(form.getAmountMinor()).isEqualTo(12_999L);
        assertThat(form.getCouponCode()).isEqualTo("WINTER");
        assertThat(form.isGift()).isTrue();
    }

    @Test
    @DisplayName("Ex08.3 · (1) a null reference is copied as null")
    void copiesNull() {
        CopyResult<OrderForm> result = copier.copy(new Order(null, 1, 0L, null, false, null), OrderForm.class);

        assertThat(result.target().getSku()).isNull();
        assertThat(result.target().getCouponCode()).isNull();
    }

    @Test
    @DisplayName("Ex08.3 · (1) a component without a setter is skipped and reported, in component order")
    void reportsSkippedComponents() {
        CopyResult<OrderForm> result = copier.copy(new Order("A", 1, 1L, "C", false, "id"), OrderForm.class);

        assertThat(result.report().copied()).containsExactly("sku", "quantity", "amountMinor", "couponCode", "gift");
        assertThat(result.report().skipped()).containsExactly("internalId");
    }
}
