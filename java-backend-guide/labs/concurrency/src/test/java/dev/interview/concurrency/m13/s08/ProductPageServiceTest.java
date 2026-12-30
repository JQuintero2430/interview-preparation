package dev.interview.concurrency.m13.s08;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class ProductPageServiceTest {

    private static final Duration BOUND = Duration.ofSeconds(10);

    // Records which thread made each call, in call order.
    private final Queue<String> calls = new ConcurrentLinkedQueue<>();

    private static ExecutorService pagePool(int threads) {
        return Executors.newFixedThreadPool(
                threads, Thread.ofPlatform().name("page-", 1).daemon().factory());
    }

    private CatalogClient catalog() {
        return id -> {
            record("catalog " + id);
            return new Product(id, "sku-" + id, "Product " + id);
        };
    }

    private PricingClient pricing() {
        return sku -> {
            record("pricing " + sku);
            return new Price(sku, 1_999);
        };
    }

    private ReviewClient reviews() {
        return id -> {
            record("reviews " + id);
            return new Rating(id, 12);
        };
    }

    private void record(String call) {
        calls.add(call + " on " + Thread.currentThread().getName());
    }

    @Test
    @DisplayName("M13 §8 · loadSequentially makes the three calls one after another on the caller's thread")
    void sequentialCallsRunOnTheCaller() {
        ProductPageService service = new ProductPageService(catalog(), pricing(), reviews(), Runnable::run);
        String caller = Thread.currentThread().getName();

        ProductPage page = service.loadSequentially("p1");

        assertThat(page)
                .isEqualTo(new ProductPage(
                        new Product("p1", "sku-p1", "Product p1"), new Price("sku-p1", 1_999), new Rating("p1", 12)));
        assertThat(calls)
                .containsExactly("catalog p1 on " + caller, "pricing sku-p1 on " + caller, "reviews p1 on " + caller);
    }

    @RepeatedTest(20)
    @DisplayName(
            "M13 §8 · load has the catalog and review calls in flight at once, and prices only after the catalog answers")
    void loadOverlapsIndependentCalls() throws InterruptedException {
        CountDownLatch bothInFlight = new CountDownLatch(2);
        CatalogClient catalog = id -> {
            awaitPartner(bothInFlight);
            return catalog().product(id);
        };
        ReviewClient reviews = id -> {
            awaitPartner(bothInFlight);
            return reviews().rating(id);
        };
        ExecutorService pool = pagePool(3);
        try {
            ProductPageService service = new ProductPageService(catalog, pricing(), reviews, pool);

            ProductPage page = service.load("p1").get(BOUND.toNanos(), TimeUnit.NANOSECONDS);

            assertThat(page.price()).isEqualTo(new Price("sku-p1", 1_999));
            assertThat(page.rating()).isEqualTo(new Rating("p1", 12));
            List<String> recorded = List.copyOf(calls);
            assertThat(recorded).hasSize(3).allMatch(call -> call.contains(" on page-"));
            assertThat(indexOf(recorded, "pricing sku-p1")).isGreaterThan(indexOf(recorded, "catalog p1"));
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §8 · a failed pricing call fails the page with a CompletionException holding the cause")
    void failedCallFailsThePage() throws InterruptedException {
        IllegalStateException failure = new IllegalStateException("pricing down");
        PricingClient brokenPricing = sku -> {
            throw failure;
        };
        ExecutorService pool = pagePool(3);
        try {
            ProductPageService service = new ProductPageService(catalog(), brokenPricing, reviews(), pool);

            assertThatThrownBy(() -> service.load("p1").join())
                    .isInstanceOf(CompletionException.class)
                    .cause()
                    .isSameAs(failure);
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    @Test
    @DisplayName("M13 §8 · loadAll returns the pages in the order of the ids")
    void loadAllKeepsOrder() throws InterruptedException {
        ExecutorService pool = pagePool(4);
        try {
            ProductPageService service = new ProductPageService(catalog(), pricing(), reviews(), pool);

            List<ProductPage> pages = service.loadAll(List.of("p3", "p1", "p2")).join();

            assertThat(pages).extracting(page -> page.product().id()).containsExactly("p3", "p1", "p2");
        } finally {
            Pools.shutdownAndAwait(pool);
        }
    }

    private static int indexOf(List<String> recorded, String prefix) {
        for (int i = 0; i < recorded.size(); i++) {
            if (recorded.get(i).startsWith(prefix)) {
                return i;
            }
        }
        throw new AssertionError(prefix + " was never called: " + recorded);
    }

    private static void awaitPartner(CountDownLatch bothInFlight) {
        bothInFlight.countDown();
        try {
            if (!bothInFlight.await(BOUND.toNanos(), TimeUnit.NANOSECONDS)) {
                throw new IllegalStateException("the other call was not in flight within " + BOUND);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
