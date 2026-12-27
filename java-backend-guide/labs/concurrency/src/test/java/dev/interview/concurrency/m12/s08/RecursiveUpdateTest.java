package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecursiveUpdateTest {

    @Test
    @DisplayName(
            "M12 §8 · computeIfAbsent that inserts the same key from its own function throws IllegalStateException(\"Recursive update\")")
    void sameKey() {
        ConcurrentHashMap<String, Integer> map = new ConcurrentHashMap<>();

        assertThatThrownBy(() -> map.computeIfAbsent("a", k -> map.computeIfAbsent("a", k2 -> 1)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Recursive update");
        assertThat(map).isEmpty(); // the reservation is removed, nothing is established
    }

    @Test
    @DisplayName("M12 §8 · a recursive insert of another key into the same empty bin is detected")
    void otherKeySameEmptyBin() {
        ConcurrentHashMap<FixedHashKey, Integer> map = new ConcurrentHashMap<>();
        FixedHashKey a = new FixedHashKey("a", 7);
        FixedHashKey b = new FixedHashKey("b", 7);

        assertThatThrownBy(() -> map.computeIfAbsent(a, k -> map.computeIfAbsent(b, k2 -> 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Recursive update");
        assertThatThrownBy(() -> map.computeIfAbsent(a, k -> {
                    map.put(b, 2);
                    return 1;
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Recursive update");
        assertThat(map).isEmpty();
    }

    @Test
    @DisplayName("M12 §8 · in a non-empty bin the check runs after the inner insert, which stays in the map")
    void otherKeySameNonEmptyBin() {
        ConcurrentHashMap<FixedHashKey, Integer> map = new ConcurrentHashMap<>();
        FixedHashKey a = new FixedHashKey("a", 7);
        FixedHashKey b = new FixedHashKey("b", 7);
        FixedHashKey c = new FixedHashKey("c", 7);
        map.put(c, 3); // the bin already has a first node

        assertThatThrownBy(() -> map.computeIfAbsent(a, k -> map.computeIfAbsent(b, k2 -> 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Recursive update");
        // The outer call failed, but the inner one had already linked its node into the bin.
        assertThat(map).containsOnlyKeys(c, b);
    }

    @Test
    @DisplayName("M12 §8 · a recursive insert into a different bin is not detected and completes")
    void otherBinIsNotDetected() {
        ConcurrentHashMap<FixedHashKey, Integer> map = new ConcurrentHashMap<>();
        FixedHashKey a = new FixedHashKey("a", 1);
        FixedHashKey b = new FixedHashKey("b", 2);

        // Breaks the Javadoc rule ("must not modify this map during computation"), yet nothing complains.
        Integer result = map.computeIfAbsent(a, k -> map.computeIfAbsent(b, k2 -> 2) + 1);

        assertThat(result).isEqualTo(3);
        assertThat(map).containsEntry(a, 3).containsEntry(b, 2);
    }

    @Test
    @DisplayName("M12 §8 · a nested merge or compute of a key that is present is not detected: the outer result wins")
    void nestedUpdateOfAPresentKeyIsLost() {
        ConcurrentHashMap<String, Integer> merged = new ConcurrentHashMap<>();
        merged.put("a", 0);
        Integer outer = merged.merge("a", 1, (old, given) -> {
            merged.merge("a", 10, Integer::sum); // the inner update runs and stores 10
            return old + given;
        });
        // No exception: the outer function's result (0 + 1) overwrites the inner update.
        assertThat(outer).isEqualTo(1);
        assertThat(merged).containsExactly(Map.entry("a", 1));

        ConcurrentHashMap<String, Integer> computed = new ConcurrentHashMap<>();
        computed.put("b", 0);
        computed.compute("b", (k, v) -> {
            computed.compute("b", (k2, v2) -> 5);
            return 1;
        });
        assertThat(computed).containsExactly(Map.entry("b", 1));
    }
}
