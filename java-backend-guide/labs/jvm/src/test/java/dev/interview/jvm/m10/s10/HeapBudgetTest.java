package dev.interview.jvm.m10.s10;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HeapBudgetTest {

    private static final long MIB = 1024L * 1024;

    @Test
    @DisplayName("M10 §10 · the heap gets the limit minus measured non-heap memory minus headroom")
    void heapIsWhatIsLeft() {
        // 2048 MiB limit, 400 MiB measured outside the heap, 25% headroom (512 MiB): 1136 MiB of heap = 55.47%
        assertThat(HeapBudget.maxRamPercentage(2048 * MIB, 400 * MIB, 0.25)).isEqualTo(55);
        // the same service with no headroom would claim 80%, which leaves nothing for what NMT cannot see
        assertThat(HeapBudget.maxRamPercentage(2048 * MIB, 400 * MIB, 0)).isEqualTo(80);
    }

    @Test
    @DisplayName("M10 §10 · a limit too small for the measured non-heap memory and headroom is rejected")
    void tooSmall() {
        assertThatThrownBy(() -> HeapBudget.maxRamPercentage(1024 * MIB, 800 * MIB, 0.25))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no room for a heap");
        assertThatThrownBy(() -> HeapBudget.maxRamPercentage(1024 * MIB, 0, 1.0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
