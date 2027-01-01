package dev.interview.concurrency.m13.ex2;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.interview.concurrency.m13.ex2.Degradation.Kind;
import dev.interview.concurrency.m13.ex2.ProductPageUnavailableException.Reason;
import dev.interview.concurrency.m13.ex2.RecordingObserver.StageRun;
import dev.interview.concurrency.m13.support.Pools;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

// Ex13.2: one test or more per acceptance criterion, named "Ex13.2 · (k) …". The fakes complete their futures on
// "downstream-" threads; the service gets a "page-" pool. Concurrency is proved with a CountDownLatch every call
// reaches, timeouts with bounds (never an exact duration), and no test sleeps. Every hold is released and both pools
// are shut down after each test.
class ProductPageServiceTest {

    private static final Duration BOUND = Duration.ofSeconds(10);
    private static final Duration SHORT = Duration.ofMillis(100);
    private static final Duration LONG = Duration.ofMinutes(2); // a timeout no test waits for
    private static final PageTimeouts RELAXED = new PageTimeouts(LONG, LONG, LONG, LONG);

    private static final Price PRICE = new Price(1999, "EUR");
    private static final Stock STOCK = Stock.of(7);
    private static final List<Review> REVIEWS = List.of(new Review(5, "arrived early"), new Review(3, "fine"));

    private final ExecutorService pageExecutor = new ThreadPoolExecutor(
            8,
            8,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(256),
            Thread.ofPlatform().name("page-", 1).daemon(true).factory());
    private final ExecutorService io = Executors.newFixedThreadPool(
            12, Thread.ofPlatform().name("downstream-", 1).daemon(true).factory());
    private final Downstream downstream = new Downstream(io);
    private final RecordingObserver observer = new RecordingObserver();
    private final List<Hold> holds = new CopyOnWriteArrayList<>();

    @AfterEach
    void releaseAndShutDown() throws InterruptedException {
        holds.forEach(Hold::release);
        Pools.shutdownAndAwait(pageExecutor, BOUND);
        Pools.shutdownAndAwait(io, BOUND);
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.2 · (1) the three calls are in flight at the same time: every fake reaches a CountDownLatch(3)"
            + " and waits there for the other two")
    void threeCallsAreInFlightTogether() throws Exception {
        CountDownLatch inFlight = new CountDownLatch(3);
        Downstreams clients = new Downstreams(
                id -> downstream.rendezvous(inFlight, BOUND, PRICE),
                id -> downstream.rendezvous(inFlight, BOUND, STOCK),
                id -> downstream.rendezvous(inFlight, BOUND, REVIEWS));

        ProductPage page = get(service(clients, RELAXED).load("p-1"));

        assertThat(inFlight.getCount()).isZero();
        assertThat(page.degradations()).isEmpty(); // a call that waited in vain would have failed its part
    }

    @RepeatedTest(20)
    @DisplayName("Ex13.2 · (1) clients that block inside their call method are still in flight together, each called"
            + " on its own page- thread, and the caller is not blocked")
    void blockingClientsAreCalledOnTheExecutor() throws Exception {
        CountDownLatch inFlight = new CountDownLatch(3);
        List<String> callers = new CopyOnWriteArrayList<>();
        Downstreams clients = new Downstreams(
                id -> blockingCall(inFlight, callers, PRICE),
                id -> blockingCall(inFlight, callers, STOCK),
                id -> blockingCall(inFlight, callers, REVIEWS));

        CompletableFuture<ProductPage> future = service(clients, RELAXED).load("p-1");
        ProductPage page = get(future); // had load() called the clients itself, this thread would hang in the first

        assertThat(page.degradations()).isEmpty();
        assertThat(callers).hasSize(3).doesNotHaveDuplicates().allMatch(name -> name.startsWith("page-"));
    }

    @Test
    @DisplayName("Ex13.2 · (2) when all three calls succeed, the page combines the three answers and records no"
            + " degradation")
    void combinesAllThreeAnswers() throws Exception {
        ProductPage page = get(service(answering(), RELAXED).load("p-1"));

        assertThat(page).isEqualTo(new ProductPage("p-1", PRICE, STOCK, REVIEWS, List.of()));
        assertThat(page.degraded()).isFalse();
        assertThat(observer.degraded()).isEmpty();
    }

    @Test
    @DisplayName("Ex13.2 · (3) a failed reviews call gives the page with no reviews and a recorded REVIEWS FAILED"
            + " degradation; a failed stock call gives unknown stock")
    void optionalFailuresDegradeThePage() throws Exception {
        IllegalStateException reviewsDown = new IllegalStateException("reviews: 503");
        Downstreams reviewsFail = new Downstreams(
                id -> downstream.answer(PRICE), id -> downstream.answer(STOCK), id -> downstream.fail(reviewsDown));

        ProductPage page = get(service(reviewsFail, RELAXED).load("p-1"));

        assertThat(page.price()).isEqualTo(PRICE);
        assertThat(page.stock()).isEqualTo(STOCK);
        assertThat(page.reviews()).isEmpty();
        Degradation degradation = new Degradation(PagePart.REVIEWS, Kind.FAILED, reviewsDown.toString());
        assertThat(page.degradations()).containsExactly(degradation);
        assertThat(observer.degraded()).containsExactly(new RecordingObserver.Degraded("p-1", degradation));

        Downstreams stockFails = new Downstreams(
                id -> downstream.answer(PRICE),
                id -> downstream.fail(new IllegalStateException("stock: 500")),
                id -> downstream.answer(REVIEWS));
        ProductPage withoutStock = get(service(stockFails, RELAXED).load("p-2"));
        assertThat(withoutStock.stock()).isEqualTo(Stock.unknown());
        assertThat(withoutStock.reviews()).isEqualTo(REVIEWS);
        assertThat(withoutStock.degradations())
                .extracting(Degradation::part, Degradation::kind)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(PagePart.STOCK, Kind.FAILED));
    }

    @Test
    @DisplayName("Ex13.2 · (3) a failed price call fails the whole page with ProductPageUnavailableException"
            + " PRICE_FAILED, caused by the client's exception")
    void failedPriceFailsThePage() {
        IllegalStateException priceDown = new IllegalStateException("pricing: 500");
        Downstreams clients = new Downstreams(
                id -> downstream.fail(priceDown), id -> downstream.answer(STOCK), id -> downstream.answer(REVIEWS));

        CompletableFuture<ProductPage> page = service(clients, RELAXED).load("p-1");

        ProductPageUnavailableException failure = pageFailure(page);
        assertThat(failure.reason()).isEqualTo(Reason.PRICE_FAILED);
        assertThat(failure.productId()).isEqualTo("p-1");
        assertThat(failure).hasCauseReference(priceDown);
    }

    @Test
    @DisplayName("Ex13.2 · (3) a client that throws instead of returning a failed future is treated the same: an"
            + " optional part degrades, the price fails the page")
    void clientsThatThrowAreTreatedLikeFailedFutures() throws Exception {
        IllegalArgumentException thrown = new IllegalArgumentException("bad product id");
        Downstreams reviewsThrow =
                new Downstreams(id -> downstream.answer(PRICE), id -> downstream.answer(STOCK), id -> {
                    throw thrown;
                });
        ProductPage page = get(service(reviewsThrow, RELAXED).load("p-1"));
        assertThat(page.degradations()).containsExactly(Degradation.failed(PagePart.REVIEWS, thrown));

        Downstreams priceThrows = new Downstreams(
                id -> {
                    throw thrown;
                },
                id -> downstream.answer(STOCK),
                id -> downstream.answer(REVIEWS));
        ProductPageUnavailableException failure =
                pageFailure(service(priceThrows, RELAXED).load("p-2"));
        assertThat(failure.reason()).isEqualTo(Reason.PRICE_FAILED);
        assertThat(failure).hasCauseReference(thrown);
    }

    @Test
    @DisplayName("Ex13.2 · (3) a failed price fails the page at once, while the optional calls still hang, where"
            + " allOf and thenCombine alone would wait for them")
    void failedPriceFailsThePageWithoutWaitingForOptionalCalls() throws Exception {
        Hold stock = hold();
        Hold reviews = hold();
        Downstreams clients = new Downstreams(
                id -> downstream.fail(new IllegalStateException("pricing: 500")),
                id -> downstream.hang(stock, STOCK),
                id -> downstream.hang(reviews, REVIEWS));

        ProductPageUnavailableException failure =
                pageFailure(service(clients, RELAXED).load("p-1"));

        assertThat(failure.reason()).isEqualTo(Reason.PRICE_FAILED);
        assertThat(stock.finished()).isFalse(); // still hanging: the page did not wait for it
        assertThat(reviews.finished()).isFalse();

        // the contrast: a failed input does not complete allOf or thenCombine while another input is pending
        CompletableFuture<Price> failed = CompletableFuture.failedFuture(new IllegalStateException("pricing: 500"));
        CompletableFuture<Stock> pending = new CompletableFuture<>();
        CompletableFuture<Void> all = CompletableFuture.allOf(failed, pending);
        CompletableFuture<String> combined = failed.thenCombine(pending, (p, s) -> "page");
        assertThat(all.isDone()).isFalse();
        assertThat(combined.isDone()).isFalse();
        pending.complete(STOCK);
        assertThat(all.isCompletedExceptionally()).isTrue();
        assertThat(combined.isCompletedExceptionally()).isTrue();
    }

    @Test
    @DisplayName("Ex13.2 · (4) optional calls that never answer are cut by their own timeouts: completeOnTimeout"
            + " serves the fallbacks, recorded as TIMED_OUT, within the bound")
    void optionalCallsAreCutByTheirOwnTimeouts() throws Exception {
        Downstreams clients = new Downstreams(
                id -> downstream.answer(PRICE),
                id -> downstream.hang(hold(), STOCK),
                id -> downstream.hang(hold(), REVIEWS));
        PageTimeouts timeouts = new PageTimeouts(LONG, SHORT, SHORT, LONG);

        long start = System.nanoTime();
        ProductPage page = get(service(clients, timeouts).load("p-1"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isGreaterThanOrEqualTo(SHORT).isLessThan(BOUND);
        assertThat(page.price()).isEqualTo(PRICE);
        assertThat(page.stock()).isEqualTo(Stock.unknown());
        assertThat(page.reviews()).isEmpty();
        assertThat(page.degradations())
                .containsExactlyInAnyOrder(
                        new Degradation(PagePart.STOCK, Kind.TIMED_OUT, "no answer within PT0.1S"),
                        new Degradation(PagePart.REVIEWS, Kind.TIMED_OUT, "no answer within PT0.1S"));
    }

    @Test
    @DisplayName("Ex13.2 · (4) a price call that never answers is cut by its own orTimeout: the page fails with"
            + " PRICE_TIMED_OUT, caused by a TimeoutException, within the bound and long before the deadline")
    void criticalCallIsCutByItsOwnTimeout() {
        Downstreams clients = new Downstreams(
                id -> downstream.hang(hold(), PRICE), id -> downstream.answer(STOCK), id -> downstream.answer(REVIEWS));
        PageTimeouts timeouts = new PageTimeouts(SHORT, LONG, LONG, LONG);

        long start = System.nanoTime();
        ProductPageUnavailableException failure =
                pageFailure(service(clients, timeouts).load("p-1"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isGreaterThanOrEqualTo(SHORT).isLessThan(BOUND);
        assertThat(failure.reason()).isEqualTo(Reason.PRICE_TIMED_OUT);
        assertThat(failure).hasCauseInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("Ex13.2 · (5) the page deadline fails the page with DEADLINE_EXCEEDED within its bound, while every"
            + " call is still within its own timeout")
    void deadlineFailsThePageWhileEachCallIsWithinItsTimeout() {
        Downstreams clients = new Downstreams(
                id -> downstream.hang(hold(), PRICE),
                id -> downstream.hang(hold(), STOCK),
                id -> downstream.hang(hold(), REVIEWS));
        PageTimeouts timeouts = new PageTimeouts(LONG, LONG, LONG, SHORT);

        long start = System.nanoTime();
        ProductPageUnavailableException failure =
                pageFailure(service(clients, timeouts).load("p-1"));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - start);

        assertThat(elapsed).isGreaterThanOrEqualTo(SHORT).isLessThan(BOUND);
        assertThat(failure.reason()).isEqualTo(Reason.DEADLINE_EXCEEDED);
        assertThat(failure).hasMessage("product page p-1 unavailable: DEADLINE_EXCEEDED (no page within PT0.1S)");
        assertThat(failure).hasCauseInstanceOf(TimeoutException.class);
    }

    @Test
    @DisplayName("Ex13.2 · (6) no stage runs on a ForkJoinPool.commonPool thread: across six outcomes every stage ran"
            + " on a page- thread, timeouts included; the common pool is refused as the executor")
    void noStageRunsOnTheCommonPool() throws Exception {
        get(service(answering(), RELAXED).load("success"));
        get(service(clientsWith(id -> downstream.fail(new IllegalStateException("down"))), RELAXED)
                .load("reviews-failed"));
        Downstreams stockHangs = new Downstreams(
                id -> downstream.answer(PRICE), id -> downstream.hang(hold(), STOCK), id -> downstream.answer(REVIEWS));
        get(service(stockHangs, new PageTimeouts(LONG, SHORT, LONG, LONG)).load("stock-timeout"));
        Downstreams priceFails = new Downstreams(
                id -> downstream.fail(new IllegalStateException("down")),
                id -> downstream.answer(STOCK),
                id -> downstream.answer(REVIEWS));
        pageFailure(service(priceFails, RELAXED).load("price-failed"));
        Downstreams priceHangs = new Downstreams(
                id -> downstream.hang(hold(), PRICE), id -> downstream.answer(STOCK), id -> downstream.answer(REVIEWS));
        pageFailure(
                service(priceHangs, new PageTimeouts(SHORT, LONG, LONG, LONG)).load("price-timeout"));
        Downstreams allHang = new Downstreams(
                id -> downstream.hang(hold(), PRICE),
                id -> downstream.hang(hold(), STOCK),
                id -> downstream.hang(hold(), REVIEWS));
        pageFailure(service(allHang, new PageTimeouts(LONG, LONG, LONG, SHORT)).load("deadline"));
        Pools.shutdownAndAwait(pageExecutor, BOUND); // every stage that was going to run has run

        List<StageRun> runs = observer.stages();
        assertThat(runs)
                .isNotEmpty()
                .allSatisfy(run -> assertThat(run.thread()).startsWith("page-").doesNotContain("commonPool"));
        Set<String> stages = runs.stream().map(StageRun::stage).collect(Collectors.toSet());
        assertThat(stages)
                .contains(
                        "price:call",
                        "stock:call",
                        "reviews:call",
                        "stock:value",
                        "reviews:fallback",
                        "price:failure",
                        "price:fail-fast",
                        "page:assemble",
                        "page:failure",
                        "price:stop",
                        "stock:stop",
                        "reviews:stop");
        assertThatThrownBy(() -> new ProductPageService(answering(), RELAXED, ForkJoinPool.commonPool(), observer))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("a product page needs its own executor, not the common pool");
    }

    @Test
    @DisplayName("Ex13.2 · (7) a timed-out call whose client ignores cancellation keeps running after the page is"
            + " served; its late answer is discarded")
    void timedOutWorkKeepsRunningWhenTheClientIgnoresCancel() throws Exception {
        Hold stock = hold();
        AtomicReference<CompletableFuture<Stock>> clientFuture = new AtomicReference<>();
        Downstreams clients = clientsWithStock(id -> {
            clientFuture.set(downstream.hang(stock, Stock.of(99)));
            return clientFuture.get();
        });
        CompletableFuture<ProductPage> future =
                service(clients, new PageTimeouts(LONG, SHORT, LONG, LONG)).load("p-1");

        ProductPage page = get(future);
        assertThat(page.stock()).isEqualTo(Stock.unknown());
        Awaitility.await()
                .atMost(BOUND)
                .until(() ->
                        clientFuture.get() != null && clientFuture.get().isCancelled()); // the service did its part
        assertThat(stock.awaitStarted(BOUND)).isTrue();
        assertThat(stock.finished()).isFalse(); // but nothing told the work: it is still running

        stock.release();
        assertThat(stock.awaitFinished(BOUND)).isTrue();
        assertThat(stock.interrupted()).isFalse();
        assertThat(future.resultNow().stock()).isEqualTo(Stock.unknown()); // the late 99 went nowhere
    }

    @Test
    @DisplayName("Ex13.2 · (7) a client whose future stops its work on cancel: the service cancels it when the part"
            + " times out, and the work is interrupted without being released")
    void cancelableClientStopsItsWorkWhenThePartTimesOut() throws Exception {
        Hold stock = hold();
        Downstreams clients = clientsWithStock(id -> downstream.hangCancelably(stock, Stock.of(99)));

        ProductPage page =
                get(service(clients, new PageTimeouts(LONG, SHORT, LONG, LONG)).load("p-1"));

        assertThat(page.stock()).isEqualTo(Stock.unknown());
        assertThat(stock.awaitFinished(BOUND)).isTrue();
        assertThat(stock.interrupted()).isTrue();
    }

    @Test
    @DisplayName("Ex13.2 · (7) a page that misses its deadline cancels all three calls, and cancelable clients stop"
            + " their work")
    void missedDeadlineStopsEveryCall() throws Exception {
        List<Hold> calls = List.of(hold(), hold(), hold());
        Downstreams clients = new Downstreams(
                id -> downstream.hangCancelably(calls.get(0), PRICE),
                id -> downstream.hangCancelably(calls.get(1), STOCK),
                id -> downstream.hangCancelably(calls.get(2), REVIEWS));

        ProductPageUnavailableException failure = pageFailure(
                service(clients, new PageTimeouts(LONG, LONG, LONG, SHORT)).load("p-1"));

        assertThat(failure.reason()).isEqualTo(Reason.DEADLINE_EXCEEDED);
        for (Hold call : calls) {
            assertThat(call.awaitFinished(BOUND)).isTrue();
            assertThat(call.interrupted()).isTrue();
        }
        assertThat(downstream.handedOut()).hasSize(3).allMatch(CompletableFuture::isCancelled);
    }

    private ProductPageService service(Downstreams clients, PageTimeouts timeouts) {
        return new ProductPageService(clients, timeouts, pageExecutor, observer);
    }

    private Downstreams answering() {
        return clientsWith(id -> downstream.answer(REVIEWS));
    }

    private Downstreams clientsWith(ReviewClient reviews) {
        return new Downstreams(id -> downstream.answer(PRICE), id -> downstream.answer(STOCK), reviews);
    }

    private Downstreams clientsWithStock(StockClient stock) {
        return new Downstreams(id -> downstream.answer(PRICE), stock, id -> downstream.answer(REVIEWS));
    }

    private Hold hold() {
        Hold hold = new Hold();
        holds.add(hold);
        return hold;
    }

    private static <T> CompletableFuture<T> blockingCall(CountDownLatch inFlight, List<String> callers, T value) {
        callers.add(Thread.currentThread().getName());
        return CompletableFuture.completedFuture(Downstream.meet(inFlight, BOUND, value));
    }

    private static ProductPage get(CompletableFuture<ProductPage> page) throws Exception {
        return page.get(BOUND.toNanos(), TimeUnit.NANOSECONDS);
    }

    // Waits within the bound for the page to fail and returns the domain exception get() reports as the cause.
    private static ProductPageUnavailableException pageFailure(CompletableFuture<ProductPage> page) {
        Throwable thrown =
                org.assertj.core.api.Assertions.catchThrowable(() -> page.get(BOUND.toNanos(), TimeUnit.NANOSECONDS));
        assertThat(thrown).isInstanceOf(ExecutionException.class);
        assertThat(thrown.getCause()).isInstanceOf(ProductPageUnavailableException.class);
        return (ProductPageUnavailableException) thrown.getCause();
    }
}
