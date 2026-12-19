package dev.interview.concurrency.m11.s10;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;

// M11 §10: safe publication of an object with plain fields through java.util.concurrent hand-offs. Asserted as an
// invariant: the receiving thread always sees the object as the sending thread built it, because the library's
// "Memory Consistency Properties" give an edge from the put (or the submit) to the take (or the task).
class HandoffPublicationTest {

    private static final Duration BOUND = Duration.ofSeconds(5);
    private static final Map<String, Integer> DISCOUNTS =
            Map.of("books", 10, "games", 15, "music", 5, "toys", 20, "tools", 25);

    @RepeatedTest(50)
    @DisplayName("M11 §10 · an object handed off through a BlockingQueue is seen fully built")
    void blockingQueueHandoff_consumerSeesTheLoadedRules() throws InterruptedException {
        BlockingQueue<PricingRules> queue = new ArrayBlockingQueue<>(1);
        AtomicReference<Seen> seen = new AtomicReference<>();
        Thread consumer = Thread.ofPlatform().name("m11-s10-consumer").daemon().start(() -> {
            try {
                seen.set(Seen.readBy(queue.poll(BOUND.toSeconds(), TimeUnit.SECONDS)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread producer = Thread.ofPlatform()
                .name("m11-s10-producer")
                .daemon()
                .start(() -> queue.add(new PricingRules().load(42, DISCOUNTS)));

        assertThat(producer.join(BOUND)).as("producer ended").isTrue();
        assertThat(consumer.join(BOUND.plus(BOUND))).as("consumer ended").isTrue();
        assertThat(seen.get()).isEqualTo(Seen.EXPECTED);
    }

    @RepeatedTest(50)
    @DisplayName("M11 §10 · an object built before submit is seen fully built by the executor's task")
    void executorSubmission_taskSeesTheLoadedRules() throws InterruptedException, ExecutionException, TimeoutException {
        try (ExecutorService pool = Executors.newSingleThreadExecutor()) {
            // Start the single worker before the build, so the submit edge, not Thread.start, is what publishes the
            // rules.
            pool.submit(() -> {}).get(BOUND.toSeconds(), TimeUnit.SECONDS);
            PricingRules rules = new PricingRules().load(42, DISCOUNTS);
            Future<Seen> seen = pool.submit(() -> Seen.readBy(rules)); // the worker reads the fields itself

            assertThat(seen.get(BOUND.toSeconds(), TimeUnit.SECONDS)).isEqualTo(Seen.EXPECTED);
        }
    }

    // What the receiving thread read, captured on that thread: the version and the discount of every category.
    private record Seen(long version, int categoryCount, Map<String, Integer> discounts) {

        static final Seen EXPECTED = new Seen(42, DISCOUNTS.size(), DISCOUNTS);

        static Seen readBy(PricingRules rules) {
            if (rules == null) {
                return null;
            }
            Map<String, Integer> discounts = new HashMap<>();
            DISCOUNTS.keySet().forEach(category -> discounts.put(category, rules.discountPercent(category)));
            return new Seen(rules.version(), rules.categoryCount(), Map.copyOf(discounts));
        }
    }
}
