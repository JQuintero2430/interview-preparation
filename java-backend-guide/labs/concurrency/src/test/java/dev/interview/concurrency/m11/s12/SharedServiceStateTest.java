package dev.interview.concurrency.m11.s12;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// M11 §12: one service instance shared by request threads. The first two tests force the overlap (the first checkout
// is held inside pricing while a second checkout runs to the end), so their results are determined, not raced: every
// write to the field is ordered by happens-before edges (latches and Future.get), and the held checkout's later read
// must see the last of them. The repeated tests let the scheduler interleave freely and assert only the invariant
// (stateless) or the permitted set (stateful).
class SharedServiceStateTest {

    private static final long BOUND_SECONDS = 10;
    private static final int THREADS = 8;
    private static final int ORDERS_PER_THREAD = 500;
    private static final PriceList PRICES = new PriceList(Map.of("book", 1_500L, "pen", 200L));
    private static final Order ALICE = new Order("order-alice", Map.of("book", 2));
    private static final Order BOB = new Order("order-bob", Map.of("pen", 1));

    @Test
    @DisplayName("M11 §12 · a mutable field in a shared service mixes requests only through shared state:"
            + " the stateful service, overlapped, returns Bob's order id with Alice's total")
    void statefulService_overlappedCheckout_returnsAnotherRequestsOrderId() throws Exception {
        SlowFirstPricing pricing = new SlowFirstPricing(PRICES);
        Receipt alice = checkoutOverlapped(new StatefulCheckoutService(pricing), pricing);

        assertThat(alice).isEqualTo(new Receipt("order-bob", 3_000L));
    }

    @Test
    @DisplayName("M11 §12 · a mutable field in a shared service mixes requests only through shared state:"
            + " the stateless service, overlapped the same way, returns Alice's receipt")
    void statelessService_overlappedCheckout_returnsItsOwnReceipt() throws Exception {
        SlowFirstPricing pricing = new SlowFirstPricing(PRICES);
        Receipt alice = checkoutOverlapped(new StatelessCheckoutService(pricing), pricing);

        assertThat(alice).isEqualTo(new Receipt("order-alice", 3_000L));
    }

    @RepeatedTest(20)
    @DisplayName("M11 §12 · the stateless service is always correct when 8 threads check out at once")
    void statelessService_underContention_everyReceiptMatchesItsOrder() throws InterruptedException {
        CheckoutService service = new StatelessCheckoutService(PRICES);

        List<Mismatch> mismatches = Concurrently.run(THREADS, thread -> checkoutAll(service, ordersOf(thread)));

        assertThat(mismatches).isEmpty();
    }

    @RepeatedTest(20)
    @DisplayName("M11 §12 · the stateful service under contention: every receipt names some submitted order and"
            + " carries some submitted total (permitted set)")
    void statefulService_underContention_staysWithinThePermittedSet() throws InterruptedException {
        CheckoutService service = new StatefulCheckoutService(PRICES);
        Map<String, Long> totalById = IntStream.range(0, THREADS)
                .mapToObj(SharedServiceStateTest::ordersOf)
                .flatMap(List::stream)
                .collect(Collectors.toMap(Order::id, PRICES::totalOf));

        List<Mismatch> mismatches = Concurrently.run(THREADS, thread -> checkoutAll(service, ordersOf(thread)));

        // Permitted set only: a receipt may pair any submitted id with any submitted total. Whether a mismatch
        // happens on a given run is not asserted.
        Set<Long> totals = Set.copyOf(totalById.values());
        assertThat(mismatches).allSatisfy(mismatch -> {
            assertThat(totalById).containsKey(mismatch.actual().orderId());
            assertThat(totals).contains(mismatch.actual().totalCents());
        });
    }

    private static Receipt checkoutOverlapped(CheckoutService service, SlowFirstPricing pricing) throws Exception {
        try (ExecutorService requests = Executors.newFixedThreadPool(2)) {
            try {
                Future<Receipt> alice = requests.submit(() -> service.checkout(ALICE));
                pricing.awaitFirstCallInside(); // Alice's checkout is now held inside pricing
                Receipt bob = requests.submit(() -> service.checkout(BOB)).get(BOUND_SECONDS, TimeUnit.SECONDS);
                assertThat(bob).isEqualTo(new Receipt("order-bob", 200L));
                pricing.releaseFirstCall();
                return alice.get(BOUND_SECONDS, TimeUnit.SECONDS);
            } finally {
                pricing.releaseFirstCall(); // never leave a pool thread held, or closing the pool would wait
            }
        }
    }

    // Each thread checks out its own orders; order i of thread t buys (t * ORDERS_PER_THREAD + i + 1) pens, so every
    // order id has its own total.
    private static List<Order> ordersOf(int thread) {
        return IntStream.range(0, ORDERS_PER_THREAD)
                .mapToObj(i -> new Order("t" + thread + "-" + i, Map.of("pen", thread * ORDERS_PER_THREAD + i + 1)))
                .toList();
    }

    private static List<Mismatch> checkoutAll(CheckoutService service, List<Order> orders) {
        Function<Order, Receipt> expected = order -> new Receipt(order.id(), PRICES.totalOf(order));
        List<Mismatch> mismatches = new ArrayList<>();
        for (Order order : orders) {
            Receipt actual = service.checkout(order);
            if (!actual.equals(expected.apply(order))) {
                mismatches.add(new Mismatch(order, actual));
            }
        }
        return mismatches;
    }

    private record Mismatch(Order order, Receipt actual) {}
}
