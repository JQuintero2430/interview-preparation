package dev.interview.concurrency.m11.s05;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.TestReporter;

class CheckThenActTest {

    private static final int BUYERS = 8;
    private static final String SKU = "LAMP-01";

    @RepeatedTest(20)
    @DisplayName("M11 §5 · check-then-act over a ConcurrentHashMap may sell the last unit more than once")
    void racyInventory_staysWithinThePermittedSet(TestReporter reporter) throws InterruptedException {
        RacyInventory inventory = new RacyInventory(Map.of(SKU, 1));

        List<Boolean> reserved = StartTogether.run(BUYERS, () -> inventory.reserve(SKU));

        // Permitted set: at least one buyer gets the unit, any number up to all of them may, and every buyer that
        // read 1 writes 0. That more than one succeeds is possible, never asserted.
        long sold = reserved.stream().filter(Boolean::booleanValue).count();
        reporter.publishEntry("units sold from 1", Long.toString(sold));
        assertThat(sold).isBetween(1L, (long) BUYERS);
        assertThat(inventory.unitsLeft(SKU)).isZero();
    }

    @RepeatedTest(20)
    @DisplayName("M11 §5 · a reserve that checks and acts under one lock sells the last unit exactly once")
    void inventory_sellsTheLastUnitOnce() throws InterruptedException {
        Inventory inventory = new Inventory(Map.of(SKU, 1));

        List<Boolean> reserved = StartTogether.run(BUYERS, () -> inventory.reserve(SKU));

        assertThat(reserved).containsOnlyOnce(true);
        assertThat(inventory.unitsLeft(SKU)).isZero();
    }

    @RepeatedTest(20)
    @DisplayName("M11 §5 · check-then-act on a ConcurrentHashMap may run the expensive creation more than once")
    void checkThenAct_mayCreateMoreThanOnce(TestReporter reporter) throws InterruptedException {
        AtomicInteger created = new AtomicInteger();
        ClientCache<Object> cache = new ClientCache<>(endpoint -> {
            created.incrementAndGet();
            return new Object();
        });

        List<Object> clients = StartTogether.run(BUYERS, () -> cache.getCheckThenAct("billing"));

        // Permitted set: one to eight creations, one entry left in the map, and never more distinct clients handed
        // out than were created. Duplicates are possible, never asserted.
        reporter.publishEntry("clients created", Integer.toString(created.get()));
        assertThat(created.get()).isBetween(1, BUYERS);
        assertThat(cache.size()).isOne();
        assertThat(clients.stream().distinct().count()).isLessThanOrEqualTo(created.get());
    }

    @RepeatedTest(20)
    @DisplayName("M11 §5 · computeIfAbsent runs the creation once per key")
    void computeIfAbsent_createsOnce() throws InterruptedException {
        AtomicInteger created = new AtomicInteger();
        ClientCache<Object> cache = new ClientCache<>(endpoint -> {
            created.incrementAndGet();
            return new Object();
        });

        List<Object> clients = StartTogether.run(BUYERS, () -> cache.get("billing"));

        assertThat(created).hasValue(1);
        assertThat(clients.stream().distinct()).hasSize(1);
        assertThat(cache.size()).isOne();
    }
}
