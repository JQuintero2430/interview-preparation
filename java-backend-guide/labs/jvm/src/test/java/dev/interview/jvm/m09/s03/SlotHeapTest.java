package dev.interview.jvm.m09.s03;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// A 64-slot model heap filled with 32 two-slot objects, of which every other one (16 objects) is still live.
class SlotHeapTest {

    private static final Set<String> LIVE = IntStream.range(0, 32)
            .filter(i -> i % 2 == 0)
            .mapToObj(i -> "o" + i)
            .collect(Collectors.toSet());

    private SlotHeap heap;

    @BeforeEach
    void fillHeap() {
        heap = new SlotHeap(64);
        IntStream.range(0, 32)
                .forEach(i -> assertThat(heap.allocate("o" + i, 2)).isTrue());
    }

    @Test
    @DisplayName("M09 §3 · mark-sweep frees half the heap in holes too small for a four-slot object")
    void sweep_leavesFragmentedFreeSpace() {
        int visited = heap.sweep(LIVE);

        assertThat(visited).isEqualTo(64); // the sweep reads the whole heap, live or dead
        assertThat(heap.freeSlots()).isEqualTo(32);
        assertThat(heap.largestFreeRun()).isEqualTo(2);
        assertThat(heap.allocate("big", 4)).isFalse(); // enough free space, no hole big enough
    }

    @Test
    @DisplayName("M09 §3 · mark-compact slides live objects together, so the same request fits")
    void compact_removesTheHoles() {
        var forwarding = heap.compact(LIVE);

        assertThat(forwarding)
                .hasSize(16)
                .containsEntry("o0", 0)
                .containsEntry("o2", 2)
                .containsEntry("o30", 30);
        assertThat(heap.largestFreeRun()).isEqualTo(32);
        assertThat(heap.bumpPointer()).isEqualTo(32); // allocation can bump from here
        assertThat(heap.allocate("big", 4)).isTrue();
    }

    @Test
    @DisplayName("M09 §3 · copying touches only live objects and leaves the from-space empty")
    void evacuate_copiesOnlyTheLiveObjects() {
        var toSpace = new SlotHeap(64);

        int copied = heap.evacuateTo(toSpace, LIVE);

        assertThat(copied).isEqualTo(32); // 16 live objects × 2 slots; the 16 dead ones are never read
        assertThat(toSpace.bumpPointer()).isEqualTo(32);
        assertThat(toSpace.addressOf("o2")).isEqualTo(2);
        assertThat(heap.freeSlots()).isEqualTo(64);
    }
}
