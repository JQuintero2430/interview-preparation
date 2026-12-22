package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThreadLocalClearingTest {

    @Test
    @DisplayName("M11 §11 · after set(null), get returns null even with withInitial; after remove, the initial value"
            + " is computed again")
    void setNullVersusRemove() {
        AtomicInteger initialCalls = new AtomicInteger();
        ThreadLocal<String> locale = ThreadLocal.withInitial(() -> {
            initialCalls.incrementAndGet();
            return "en";
        });

        assertThat(locale.get()).isEqualTo("en");
        locale.set(null);
        assertThat(locale.get()).isNull();
        assertThat(initialCalls).hasValue(1);

        locale.remove();
        assertThat(locale.get()).isEqualTo("en");
        assertThat(initialCalls).hasValue(2);
        locale.remove();
    }
}
