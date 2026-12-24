package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NullsTest {

    @Test
    @DisplayName("M12 §8 · null keys and values throw NullPointerException")
    void nullsAreRejected() {
        ConcurrentHashMap<String, String> map = new ConcurrentHashMap<>();

        assertThatNullPointerException().isThrownBy(() -> map.put(null, "v"));
        assertThatNullPointerException().isThrownBy(() -> map.put("k", null));
        assertThatNullPointerException().isThrownBy(() -> map.get(null));
        assertThatNullPointerException().isThrownBy(() -> map.containsKey(null));
        assertThatNullPointerException().isThrownBy(() -> map.merge("k", null, (a, b) -> a));
        assertThatNullPointerException().isThrownBy(() -> map.computeIfAbsent(null, k -> "v"));
    }

    @Test
    @DisplayName(
            "M12 §8 · in a ConcurrentHashMap a null from get always means absent; in a HashMap it may be a stored null")
    void nullMeansAbsent() {
        Map<String, String> plain = new HashMap<>();
        plain.put("coupon", null);
        // HashMap: get alone cannot tell "stored null" from "absent"; a second call is needed.
        assertThat(plain.get("coupon")).isNull();
        assertThat(plain.containsKey("coupon")).isTrue();

        ConcurrentHashMap<String, String> concurrent = new ConcurrentHashMap<>();
        // A function returning null establishes no mapping, so null can only ever mean "no mapping".
        assertThat(concurrent.computeIfAbsent("coupon", k -> null)).isNull();
        assertThat(concurrent.containsKey("coupon")).isFalse();
    }
}
