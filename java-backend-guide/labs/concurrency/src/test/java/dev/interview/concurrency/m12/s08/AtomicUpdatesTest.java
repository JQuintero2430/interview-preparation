package dev.interview.concurrency.m12.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m12.support.Threads;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class AtomicUpdatesTest {

    @RepeatedTest(20)
    @DisplayName("M12 §8 · merge from many threads counts every increment")
    void mergeCountsEveryIncrement() throws InterruptedException {
        PageViews views = new PageViews();
        AtomicInteger ids = new AtomicInteger();

        Threads.runConcurrently(8, () -> {
            int id = ids.getAndIncrement();
            for (int i = 0; i < 10_000; i++) {
                views.record("page-" + ((id + i) % 16));
            }
        });

        // 8 threads × 10,000 views spread evenly over 16 pages: 5,000 per page, 80,000 in all.
        assertThat(views.snapshot()).hasSize(16);
        assertThat(views.snapshot().values())
                .allSatisfy(count -> assertThat(count).isEqualTo(5_000L));
        assertThat(views.snapshot().values().stream().mapToLong(Long::longValue).sum())
                .isEqualTo(80_000L);
    }

    @RepeatedTest(20)
    @DisplayName("M12 §8 · computeIfAbsent calls the loader once per key under contention")
    void computeIfAbsentLoadsOnce() throws InterruptedException {
        AtomicInteger loads = new AtomicInteger();
        ProductCache cache = new ProductCache(id -> {
            loads.incrementAndGet();
            return new Product(id, "Desk lamp", 4_999);
        });
        Set<Product> seen = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

        // 16 threads leave one barrier together and ask for the same absent key.
        Threads.runConcurrently(16, () -> seen.add(cache.get("sku-1")));

        assertThat(loads).hasValue(1);
        assertThat(seen).hasSize(1); // every caller got the very same instance
    }

    @Test
    @DisplayName("M12 §8 · a loader that throws leaves the key absent, and the next call loads again")
    void failedLoadIsNotCached() {
        AtomicInteger calls = new AtomicInteger();
        ProductCache cache = new ProductCache(id -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("catalog database timed out");
            }
            return new Product(id, "Desk lamp", 4_999);
        });

        assertThatThrownBy(() -> cache.get("sku-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("catalog database timed out");
        assertThat(cache.cachedCount()).isZero();

        assertThat(cache.get("sku-1").name()).isEqualTo("Desk lamp");
        assertThat(calls).hasValue(2);
    }

    @Test
    @DisplayName("M12 §8 · a loader that returns null caches nothing")
    void nullFromLoaderCachesNothing() {
        AtomicInteger calls = new AtomicInteger();
        ProductCache cache = new ProductCache(id -> {
            calls.incrementAndGet();
            return null;
        });

        assertThat(cache.get("sku-404")).isNull();
        assertThat(cache.get("sku-404")).isNull();
        assertThat(cache.cachedCount()).isZero();
        assertThat(calls).hasValue(2); // a miss for an unknown id is not remembered
    }

    @Test
    @DisplayName(
            "M12 §8 · putIfAbsent, replace(k, old, new) and remove(k, v) act only if the map holds what the caller expects")
    void conditionalOperations() {
        ConcurrentHashMap<String, String> owners = new ConcurrentHashMap<>();

        assertThat(owners.putIfAbsent("job-7", "node-a")).isNull();
        assertThat(owners.putIfAbsent("job-7", "node-b")).isEqualTo("node-a"); // already claimed

        assertThat(owners.replace("job-7", "node-b", "node-c")).isFalse(); // node-b never held it
        assertThat(owners.replace("job-7", "node-a", "node-c")).isTrue();

        assertThat(owners.remove("job-7", "node-a")).isFalse(); // a stale owner cannot release it
        assertThat(owners.remove("job-7", "node-c")).isTrue();
        assertThat(owners).isEmpty();
    }
}
