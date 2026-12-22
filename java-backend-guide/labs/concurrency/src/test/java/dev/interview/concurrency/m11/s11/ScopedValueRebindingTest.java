package dev.interview.concurrency.m11.s11;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScopedValueRebindingTest {

    private static final ScopedValue<String> TENANT = ScopedValue.newInstance();

    @Test
    @DisplayName("M11 §11 · a callee can rebind a scoped value only for its own callees; the caller's binding returns"
            + " unchanged")
    void calleeRebindsForANestedScopeOnly() {
        List<String> seen = new ArrayList<>();

        ScopedValue.where(TENANT, "acme").run(() -> {
            seen.add("caller before: " + TENANT.get());
            ScopedValue.where(TENANT, "globex").run(() -> seen.add("nested callee: " + TENANT.get()));
            seen.add("caller after: " + TENANT.get());
        });

        assertThat(seen).containsExactly("caller before: acme", "nested callee: globex", "caller after: acme");
        assertThat(TENANT.isBound()).isFalse();
    }
}
