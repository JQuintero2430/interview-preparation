package dev.interview.concurrency.m12.s09;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class SkipListTest {

    @RepeatedTest(20)
    @DisplayName("M12 §9 · ConcurrentSkipListMap keeps keys sorted under concurrent inserts")
    void sortedUnderConcurrentInserts() throws InterruptedException {
        ConcurrentSkipListMap<Integer, Integer> map = new ConcurrentSkipListMap<>();
        AtomicInteger worker = new AtomicInteger();

        // 8 threads insert disjoint keys (worker w owns the keys congruent to w mod 8) in random order.
        Threads.runConcurrently(8, () -> {
            int w = worker.getAndIncrement();
            List<Integer> keys = new ArrayList<>();
            for (int k = w; k < 40_000; k += 8) {
                keys.add(k);
            }
            Collections.shuffle(keys, ThreadLocalRandom.current());
            keys.forEach(k -> map.put(k, w));
        });

        List<Integer> keys = new ArrayList<>(map.keySet());
        assertThat(keys).hasSize(40_000).isSorted();
        assertThat(map.firstKey()).isZero();
        assertThat(map.lastKey()).isEqualTo(39_999);
        assertThat(map.size()).isEqualTo(40_000);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §9 · iterating a ConcurrentSkipListMap during inserts never throws and stays in ascending order")
    void iterationDuringInserts() throws InterruptedException {
        ConcurrentSkipListMap<Integer, Integer> map = new ConcurrentSkipListMap<>();
        for (int k = 0; k < 20_000; k += 2) {
            map.put(k, k); // even keys before the iteration starts
        }
        CountDownLatch iteratorCreated = new CountDownLatch(1);
        Thread writer = Threads.startDaemon("writer", () -> {
            awaitQuietly(iteratorCreated);
            for (int k = 1; k < 20_000; k += 2) {
                map.put(k, k); // odd keys while it runs
            }
        });

        var iterator = map.keySet().iterator();
        iteratorCreated.countDown();
        List<Integer> seen = new ArrayList<>();
        try {
            iterator.forEachRemaining(seen::add);
        } catch (ConcurrentModificationException e) {
            throw new AssertionError("weakly consistent iterators never throw CME", e);
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, writer);

        // Guaranteed: every key present at creation exactly once, in ascending order. Which odd keys it saw is
        // not specified.
        assertThat(seen).isSorted().doesNotHaveDuplicates();
        assertThat(seen.stream().filter(k -> k % 2 == 0).count()).isEqualTo(10_000);
        assertThat(map).hasSize(20_000);
    }

    @Test
    @DisplayName("M12 §9 · ConcurrentSkipListMap rejects null keys and values, and its entries reject setValue")
    void nullsAndEntrySnapshots() {
        ConcurrentSkipListMap<String, Integer> map = new ConcurrentSkipListMap<>();
        assertThatThrownBy(() -> map.put(null, 1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> map.put("a", null)).isInstanceOf(NullPointerException.class);

        map.put("a", 1);
        Map.Entry<String, Integer> entry = map.firstEntry();
        assertThatThrownBy(() -> entry.setValue(2)).isInstanceOf(UnsupportedOperationException.class);
        map.put("a", 2);
        assertThat(entry.getValue()).as("the entry is a snapshot").isEqualTo(1);
    }

    @Test
    @DisplayName("M12 §9 · range views of a ConcurrentSkipListMap are live and navigation methods find neighbors")
    void liveViewsAndNavigation() {
        ConcurrentSkipListMap<Integer, String> map = new ConcurrentSkipListMap<>(Map.of(10, "a", 20, "b", 30, "c"));
        NavigableMap<Integer, String> upTo20 = map.headMap(20, true);

        map.put(15, "x");
        map.put(25, "y");

        assertThat(upTo20).containsOnlyKeys(10, 15, 20);
        assertThat(map.ceilingKey(16)).isEqualTo(20);
        assertThat(map.floorKey(16)).isEqualTo(15);
        assertThat(map.pollFirstEntry().getKey()).isEqualTo(10);
        assertThat(upTo20).containsOnlyKeys(15, 20);
    }

    @Test
    @DisplayName("M12 §9 · a skip-list set whose comparator ties two elements keeps only one of them")
    void comparatorTiesMergeElements() {
        ConcurrentSkipListSet<Deadline> byTimeOnly =
                new ConcurrentSkipListSet<>(Comparator.comparingLong(Deadline::dueAtMillis));
        assertThat(byTimeOnly.add(new Deadline(100, "s-a"))).isTrue();
        assertThat(byTimeOnly.add(new Deadline(100, "s-b"))).isFalse(); // "equal" by the comparator

        ConcurrentSkipListSet<Deadline> withTieBreak = new ConcurrentSkipListSet<>(Deadline.ORDER);
        withTieBreak.add(new Deadline(100, "s-a"));
        withTieBreak.add(new Deadline(100, "s-b"));

        assertThat(byTimeOnly).hasSize(1);
        assertThat(withTieBreak).hasSize(2);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
