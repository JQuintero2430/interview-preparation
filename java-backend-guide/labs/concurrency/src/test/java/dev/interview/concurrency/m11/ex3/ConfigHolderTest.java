package dev.interview.concurrency.m11.ex3;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Exercise 11.3, criteria 4 and 6: the reload publishes complete snapshots, and the fields the happens-before
// argument relies on are what the argument says they are.
class ConfigHolderTest {

    private static final int READERS = 4;
    private static final int RELOADS = 2_000;
    private static final int RELOADERS = 4;
    private static final int RELOADS_EACH = 250;

    // (4) readers see whole snapshots

    @RepeatedTest(20)
    @DisplayName("Ex11.3 · (4) while one thread reloads 2,000 times, 4 readers only ever see intact snapshots whose"
            + " fields all come from one reload, in non-decreasing version order")
    void readersNeverSeeAMixedSnapshot() throws Exception {
        ConfigHolder holder = new ConfigHolder(generation(1));
        AtomicBoolean reloading = new AtomicBoolean(true);
        AtomicInteger violations = new AtomicInteger();
        AtomicLong snapshotsRead = new AtomicLong();
        CyclicBarrier start = new CyclicBarrier(READERS + 1);
        List<Thread> readers = new ArrayList<>();
        for (int i = 0; i < READERS; i++) {
            readers.add(Thread.ofPlatform()
                    .name("ex3-reader-" + i)
                    .start(() -> read(holder, start, reloading, violations, snapshotsRead)));
        }

        start.await(5, TimeUnit.SECONDS);
        for (int gen = 2; gen <= RELOADS + 1; gen++) {
            holder.reload(generation(gen));
        }
        reloading.set(false);
        for (Thread reader : readers) {
            assertThat(reader.join(Duration.ofSeconds(10))).isTrue();
        }

        assertThat(violations).hasValue(0);
        assertThat(snapshotsRead.get()).isPositive();
        assertThat(holder.current().version()).isEqualTo(RELOADS + 1);
    }

    @Test
    @DisplayName("Ex11.3 · (4) a reload with a missing or malformed property throws and readers keep the previous"
            + " snapshot")
    void failedReloadKeepsThePreviousSnapshot() {
        ConfigHolder holder = new ConfigHolder(generation(1));
        Config before = holder.current();

        assertThatThrownBy(() -> holder.reload(Map.of(Config.TIMEOUT_MS, "5")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(Config.POOL_MAX_SIZE);
        assertThatThrownBy(() -> holder.reload(Map.of(Config.POOL_MAX_SIZE, "ten", Config.TIMEOUT_MS, "5")))
                .isInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> holder.reload(Map.of(Config.POOL_MAX_SIZE, "0", Config.TIMEOUT_MS, "5")))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(holder.current()).isSameAs(before);
        assertThat(holder.reload(generation(2)).version()).isEqualTo(2);
    }

    @RepeatedTest(20)
    @DisplayName("Ex11.3 · (4) 4 threads reloading at once lose no reload: 1,000 reloads give 1,000 distinct versions")
    void concurrentReloadsLoseNothing() throws Exception {
        ConfigHolder holder = new ConfigHolder(generation(1));

        List<List<Long>> versions = Together.call(RELOADERS, () -> reloadMany(holder));

        Set<Long> distinct = new HashSet<>();
        versions.forEach(distinct::addAll);
        assertThat(distinct).hasSize(RELOADERS * RELOADS_EACH);
        assertThat(holder.current().version()).isEqualTo(RELOADERS * RELOADS_EACH + 1L);
    }

    // (6) the facts the happens-before argument uses

    @Test
    @DisplayName("Ex11.3 · (6) the proof's premises: a volatile reference, a record of final fields, and an"
            + " unmodifiable copy of the feature set")
    void fieldsTheProofReliesOn() throws Exception {
        Field current = ConfigHolder.class.getDeclaredField("current");
        assertThat(Modifier.isVolatile(current.getModifiers())).isTrue();
        assertThat(Modifier.isVolatile(Lazy.class.getDeclaredField("value").getModifiers()))
                .isTrue();
        assertThat(Config.class.isRecord()).isTrue();
        assertThat(Arrays.stream(Config.class.getDeclaredFields())
                        .filter(f -> !Modifier.isStatic(f.getModifiers()))
                        .map(Field::getModifiers))
                .hasSize(5)
                .allMatch(Modifier::isFinal);

        Set<String> source = new HashSet<>(Set.of("a"));
        Config config = Config.of(1, 10, Duration.ofSeconds(1), source);
        source.add("b");
        assertThat(config.features()).containsExactly("a");
        assertThatThrownBy(() -> config.features().add("c")).isInstanceOf(UnsupportedOperationException.class);
        assertThat(config.isIntact()).isTrue();
    }

    // helpers

    // Every field of generation n is derived from n, so a mix of two reloads is visible field by field, and the
    // checksum is a second, independent check.
    private static Map<String, String> generation(int n) {
        return Map.of(
                Config.POOL_MAX_SIZE, Integer.toString(n),
                Config.TIMEOUT_MS, Integer.toString(n),
                Config.FEATURES, "gen-" + n + ", common");
    }

    private static boolean belongsToOneReload(Config config) {
        long n = config.version();
        return config.isIntact()
                && config.poolMaxSize() == n
                && config.timeout().equals(Duration.ofMillis(n))
                && config.features().equals(Set.of("gen-" + n, "common"));
    }

    private static void read(
            ConfigHolder holder,
            CyclicBarrier start,
            AtomicBoolean reloading,
            AtomicInteger violations,
            AtomicLong snapshotsRead) {
        awaitQuietly(start);
        long lastVersion = 0;
        while (reloading.get()) {
            Config config = holder.current(); // read once, then use only the local
            if (!belongsToOneReload(config) || config.version() < lastVersion) {
                violations.incrementAndGet();
            }
            lastVersion = config.version();
            snapshotsRead.incrementAndGet();
        }
    }

    private static List<Long> reloadMany(ConfigHolder holder) {
        List<Long> versions = new ArrayList<>();
        for (int i = 0; i < RELOADS_EACH; i++) {
            versions.add(holder.reload(generation(7)).version());
        }
        return versions;
    }

    private static void awaitQuietly(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
