package dev.interview.jvm.m09.s06;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.jvm.m09.s06.LoadBarrierModel.Ref;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReferenceArray;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class LoadBarrierModelTest {

    private final LoadBarrierModel barrier = new LoadBarrierModel();

    @Test
    @DisplayName("M09 §6 · before any relocation, every load takes the fast path")
    void noRelocation_fastPathOnly() {
        var fields = new AtomicReferenceArray<Ref>(new Ref[] {barrier.allocate(100), barrier.allocate(200)});

        barrier.load(fields, 0);
        barrier.load(fields, 1);

        assertThat(barrier.slowPaths()).isZero();
    }

    @Test
    @DisplayName(
            "M09 §6 · the first load after relocation takes the slow path, heals the field, and returns the new address")
    void firstLoadAfterRelocation_healsTheField() {
        var fields = new AtomicReferenceArray<Ref>(new Ref[] {barrier.allocate(100)});
        barrier.startRelocation(Map.of(100L, 900L));

        Ref loaded = barrier.load(fields, 0);

        assertThat(loaded.address()).isEqualTo(900);
        assertThat(fields.get(0)).isEqualTo(loaded);
        assertThat(barrier.slowPaths()).isEqualTo(1);
    }

    @Test
    @DisplayName("M09 §6 · each field pays the slow path once per phase, however often it is loaded")
    void slowPath_oncePerFieldPerPhase() {
        var fields = new AtomicReferenceArray<Ref>(new Ref[] {barrier.allocate(100), barrier.allocate(200)});
        barrier.startRelocation(Map.of(100L, 900L));

        for (int i = 0; i < 1_000; i++) {
            barrier.load(fields, i % 2);
        }
        assertThat(barrier.slowPaths()).isEqualTo(2);

        barrier.startRelocation(Map.of(900L, 500L));
        for (int i = 0; i < 1_000; i++) {
            barrier.load(fields, i % 2);
        }
        assertThat(barrier.slowPaths()).isEqualTo(4);
        assertThat(fields.get(0).address()).isEqualTo(500);
        assertThat(fields.get(1).address()).isEqualTo(200);
    }

    @RepeatedTest(20)
    @DisplayName("M09 §6 · threads racing on one stale field all see the new address; at most one slow path each")
    void racingThreads_agreeOnTheNewAddress() throws Exception {
        var fields = new AtomicReferenceArray<Ref>(new Ref[] {barrier.allocate(100)});
        barrier.startRelocation(Map.of(100L, 900L));
        int threads = 4;
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            var results = new java.util.ArrayList<Future<Ref>>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return barrier.load(fields, 0);
                }));
            }
            start.countDown();
            for (var result : results) {
                assertThat(result.get().address()).isEqualTo(900);
            }
        }
        assertThat(barrier.slowPaths()).isBetween(1L, (long) threads);
        assertThat(fields.get(0).address()).isEqualTo(900);
    }
}
