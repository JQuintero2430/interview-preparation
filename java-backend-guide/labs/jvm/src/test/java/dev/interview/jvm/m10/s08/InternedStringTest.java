package dev.interview.jvm.m10.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.support.Collectable;
import java.lang.ref.WeakReference;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// R1: the string pool does not keep an interned string alive on its own; once nothing else refers to it, a
// collection can clear it like any other object.
class InternedStringTest {

    @Test
    @DisplayName("M10 §8 · an interned string with no other reference is collected")
    void internedStringIsCollectable() {
        WeakReference<String> pooled = new WeakReference<>(internFreshString());

        assertThat(Collectable.awaitCleared(pooled, Duration.ofSeconds(10))).isTrue();
    }

    private static String internFreshString() {
        String fresh =
                new StringBuilder("intern-probe-").append(System.nanoTime()).toString();
        String pooled = fresh.intern();
        assertThat(pooled).isSameAs(fresh); // first intern of this content: the pool now holds this very object
        return pooled;
    }
}
