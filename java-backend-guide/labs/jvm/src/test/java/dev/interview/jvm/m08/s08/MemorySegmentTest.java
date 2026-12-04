package dev.interview.jvm.m08.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemorySegmentTest {

    @Test
    @DisplayName("M08 §8 · an off-heap array of longs is a native segment of length × 8 bytes")
    void offHeapLongs_storesValues() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapLongs prices = OffHeapLongs.allocate(arena, 4);
            prices.set(3, 1_999L);

            assertThat(prices.isNative()).isTrue();
            assertThat(prices.byteSize()).isEqualTo(32L);
            assertThat(prices.length()).isEqualTo(4L);
            assertThat(prices.get(3)).isEqualTo(1_999L);
            assertThat(prices.get(0)).isZero();
        }
    }

    @Test
    @DisplayName("M08 §8 · a segment access out of bounds throws IndexOutOfBoundsException")
    void outOfBounds_throws() {
        try (Arena arena = Arena.ofConfined()) {
            OffHeapLongs prices = OffHeapLongs.allocate(arena, 4);

            assertThatThrownBy(() -> prices.get(4))
                    .isInstanceOf(IndexOutOfBoundsException.class)
                    .hasMessageStartingWith("Out of bound access on segment MemorySegment{ kind: native")
                    .hasMessageEndingWith("byteSize: 32 }; new offset = 32; new length = 8");
        }
    }

    @Test
    @DisplayName("M08 §8 · a segment from a closed arena cannot be accessed")
    void closedArena_throws() {
        Arena arena = Arena.ofConfined();
        OffHeapLongs prices = OffHeapLongs.allocate(arena, 4);
        prices.set(0, 42L);
        arena.close();

        assertThat(arena.scope().isAlive()).isFalse();
        assertThatThrownBy(() -> prices.get(0))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Already closed");
        assertThatThrownBy(arena::close).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("M08 §8 · a confined segment used or closed from another thread throws WrongThreadException")
    void confinedArena_rejectsOtherThreads() throws Exception {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(ValueLayout.JAVA_LONG);

            assertThat(failureInAnotherThread(() -> segment.get(ValueLayout.JAVA_LONG, 0)))
                    .isInstanceOf(WrongThreadException.class)
                    .hasMessage("Attempted access outside owning thread");
            assertThat(failureInAnotherThread(arena::close)).isInstanceOf(WrongThreadException.class);
        }
    }

    @Test
    @DisplayName("M08 §8 · a shared segment can be read from another thread")
    void sharedArena_allowsOtherThreads() throws Exception {
        try (Arena arena = Arena.ofShared()) {
            MemorySegment segment = arena.allocate(ValueLayout.JAVA_LONG);
            segment.set(ValueLayout.JAVA_LONG, 0, 7L);

            long read = CompletableFuture.supplyAsync(() -> segment.get(ValueLayout.JAVA_LONG, 0))
                    .get();

            assertThat(read).isEqualTo(7L);
        }
    }

    @Test
    @DisplayName("M08 §8 · the global and automatic arenas cannot be closed")
    void globalAndAutoArenas_cannotBeClosed() {
        assertThatThrownBy(() -> Arena.global().close()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> Arena.ofAuto().close()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("M08 §8 · a segment over a Java array is a heap segment")
    void heapSegment_wrapsArray() {
        int[] values = {1, 2, 3};
        MemorySegment segment = MemorySegment.ofArray(values);
        segment.setAtIndex(ValueLayout.JAVA_INT, 2, 30);

        assertThat(segment.isNative()).isFalse();
        assertThat(segment.byteSize()).isEqualTo(12L);
        assertThat(values[2]).isEqualTo(30);
    }

    private static Throwable failureInAnotherThread(Runnable action) throws InterruptedException {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread thread = Thread.ofPlatform().start(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                failure.set(e);
            }
        });
        thread.join();
        return failure.get();
    }
}
