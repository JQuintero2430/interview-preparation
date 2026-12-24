package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;

import dev.interview.concurrency.m12.support.Threads;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

class WeaklyConsistentIterationTest {

    @RepeatedTest(20)
    @DisplayName("M12 §8 · an iterator created before concurrent puts never throws ConcurrentModificationException")
    void iteratorSurvivesConcurrentPuts() throws InterruptedException {
        ConcurrentHashMap<String, Integer> map = new ConcurrentHashMap<>();
        for (int i = 0; i < 1_000; i++) {
            map.put("old-" + i, i);
        }
        CountDownLatch iteratorCreated = new CountDownLatch(1);
        // 20,000 new keys force several resizes while the iteration runs.
        Thread writer = Threads.startDaemon("writer", () -> {
            awaitQuietly(iteratorCreated);
            for (int i = 0; i < 20_000; i++) {
                map.put("new-" + i, i);
            }
        });

        Iterator<String> keys = map.keySet().iterator();
        iteratorCreated.countDown();
        List<String> seen = new ArrayList<>();
        while (keys.hasNext()) {
            seen.add(keys.next());
        }
        Threads.joinAll(Threads.DEFAULT_BOUND, writer);

        // Guaranteed (package summary): every element present at construction, exactly once. Which new keys the
        // iterator saw is not specified, so only the bounds are asserted.
        for (int i = 0; i < 1_000; i++) {
            assertThat(Collections.frequency(seen, "old-" + i)).isEqualTo(1);
        }
        assertThat(seen.size()).isBetween(1_000, 21_000);
        assertThat(map).hasSize(21_000);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
