package dev.interview.concurrency.m11.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// M11 §10: the two shapes of the rules object. What a racing reader may see is claimed from JLS §17.5 only; these tests
// check the structure the guarantee depends on, and what the default state of the two-step object looks like.
class FinalFieldsTest {

    private static final Map<String, Integer> DISCOUNTS = Map.of("books", 10, "games", 15);

    @Test
    @DisplayName("M11 §10 · every field of FrozenPricingRules is final, none of PricingRules is")
    void finalFieldShapes() {
        assertThat(fieldsOf(FrozenPricingRules.class)).isNotEmpty().allMatch(field -> isFinal(field));
        assertThat(fieldsOf(PricingRules.class)).isNotEmpty().noneMatch(field -> isFinal(field));
    }

    @Test
    @DisplayName("M11 §10 · FrozenPricingRules copies the map: later changes to the caller's map do not reach it")
    void frozenRules_copyTheCallersMap() {
        Map<String, Integer> source = new HashMap<>(DISCOUNTS);
        FrozenPricingRules rules = new FrozenPricingRules(7, source);

        source.put("books", 90);
        source.put("toys", 50);

        assertThat(rules.discountPercent("books")).isEqualTo(10);
        assertThat(rules.discountPercent("toys")).isZero();
        assertThat(rules.categoryCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("M11 §10 · FrozenPricingRules keeps an unmodifiable map, so nobody can change it after the freeze")
    void frozenRules_mapIsUnmodifiable() throws ReflectiveOperationException {
        Field field = FrozenPricingRules.class.getDeclaredField("discountPercentByCategory");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Integer> held = (Map<String, Integer>) field.get(new FrozenPricingRules(7, DISCOUNTS));

        assertThatThrownBy(() -> held.put("books", 90)).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("M11 §10 · PricingRules in its default state has version 0 and fails with NullPointerException")
    void twoStepRules_defaultStateIsBroken() {
        PricingRules notLoaded = new PricingRules();

        assertThat(notLoaded.version()).isZero();
        assertThatNullPointerException().isThrownBy(() -> notLoaded.discountPercent("books"));
    }

    @Test
    @DisplayName("M11 §10 · PricingRules after load, in the loading thread, has its version and every category")
    void twoStepRules_loadedInTheSameThread() {
        PricingRules rules = new PricingRules().load(7, DISCOUNTS);

        assertThat(rules.version()).isEqualTo(7);
        assertThat(rules.discountPercent("games")).isEqualTo(15);
        assertThat(rules.categoryCount()).isEqualTo(2);
    }

    private static Field[] fieldsOf(Class<?> type) {
        return Arrays.stream(type.getDeclaredFields())
                .filter(field -> !field.isSynthetic())
                .toArray(Field[]::new);
    }

    private static boolean isFinal(Field field) {
        return Modifier.isFinal(field.getModifiers());
    }
}
