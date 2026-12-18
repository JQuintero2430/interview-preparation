package dev.interview.concurrency.m11.s09;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M11 §9: one reload thread swaps complete PriceRules snapshots into a RulesRegistry while reader threads keep
// reading it. Asserted as invariants: every snapshot a reader gets is whole (all categories, all from one reload), the
// versions one reader sees never go backwards, and every reader ends up seeing the last reload.
class SnapshotTest {

    private static final List<String> CATEGORIES = List.of("books", "games", "garden", "kitchen", "toys");
    private static final int RELOADS = 500;
    private static final int READERS = 3;
    private static final Duration BOUND = Duration.ofSeconds(5);

    @RepeatedTest(20)
    @DisplayName("M11 §9 · an immutable snapshot published through a volatile reference is always seen whole")
    void readers_seeWholeSnapshotsInOrder_andTheLastOne() throws InterruptedException {
        RulesRegistry registry = new RulesRegistry(reload(0));
        Queue<String> violations = new ConcurrentLinkedQueue<>();
        CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < READERS; i++) {
            threads.add(Thread.ofPlatform()
                    .name("m11-s09-request-" + i)
                    .daemon()
                    .start(() -> readUntilLastReload(registry, go, violations)));
        }
        threads.add(Thread.ofPlatform().name("m11-s09-reload").daemon().start(() -> {
            awaitQuietly(go);
            for (int version = 1; version <= RELOADS; version++) {
                registry.replace(reload(version));
            }
        }));

        go.countDown();
        for (Thread thread : threads) {
            assertThat(thread.join(BOUND.plus(BOUND)))
                    .as("%s ended", thread.getName())
                    .isTrue();
        }
        assertThat(violations).isEmpty();
    }

    @Test
    @DisplayName("M11 §9 · a PriceRules snapshot cannot be changed after it is built")
    void priceRules_isImmutable() {
        Map<String, Integer> source = new LinkedHashMap<>(Map.of("books", 10));
        PriceRules rules = new PriceRules(1, source);

        source.put("books", 99);

        assertThat(rules.discountPercent("books")).isEqualTo(10);
        assertThat(rules.discountPercent("unknown")).isZero();
        assertThat(rules.discountPercentByCategory()).isUnmodifiable();
    }

    // Reads the registry once per "request" until it sees the last reload or the bound runs out, recording any
    // snapshot that is not whole, any version lower than one seen before, and a reader that never saw the last one.
    private static void readUntilLastReload(RulesRegistry registry, CountDownLatch go, Queue<String> violations) {
        awaitQuietly(go);
        long deadline = System.nanoTime() + BOUND.toNanos();
        long lastVersion = -1;
        while (lastVersion < RELOADS && System.nanoTime() - deadline < 0) {
            PriceRules rules = registry.current();
            if (!isWhole(rules)) {
                violations.add("not whole: " + rules);
            }
            if (rules.version() < lastVersion) {
                violations.add("went back from " + lastVersion + " to " + rules.version());
            }
            lastVersion = rules.version();
        }
        if (lastVersion != RELOADS) {
            violations.add(Thread.currentThread().getName() + " never saw reload " + RELOADS + ", last " + lastVersion);
        }
    }

    // One reload: every category gets the same percentage, derived from the version, so a mix of two reloads shows.
    private static PriceRules reload(long version) {
        Map<String, Integer> percents = new LinkedHashMap<>();
        for (String category : CATEGORIES) {
            percents.put(category, percentFor(version));
        }
        return new PriceRules(version, percents);
    }

    private static boolean isWhole(PriceRules rules) {
        Map<String, Integer> percents = rules.discountPercentByCategory();
        return percents.keySet().equals(Set.copyOf(CATEGORIES))
                && percents.values().stream().allMatch(p -> p == percentFor(rules.version()));
    }

    private static int percentFor(long version) {
        return (int) (version % 50);
    }

    private static void awaitQuietly(CountDownLatch go) {
        try {
            go.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
