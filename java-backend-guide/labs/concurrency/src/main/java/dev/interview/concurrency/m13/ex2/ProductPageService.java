package dev.interview.concurrency.m13.ex2;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Stream;

// Builds a product page from three downstream calls made at the same time (Ex13.2). The price is critical: its
// failure or timeout (orTimeout) fails the page at once with ProductPageUnavailableException. Stock and reviews are
// optional: a failure or a timeout (completeOnTimeout) puts a fallback in their place and records a Degradation.
// A deadline bounds the whole page. Every stage runs on the injected executor, never the common pool, and a part
// that has settled, or a page that has failed, cancels the client futures it no longer needs.
public final class ProductPageService {

    private final Downstreams clients;
    private final PageTimeouts timeouts;
    private final PageStages stages;
    private final PageObserver observer;

    public ProductPageService(Downstreams clients, PageTimeouts timeouts, Executor executor, PageObserver observer) {
        if (executor == ForkJoinPool.commonPool()) {
            throw new IllegalArgumentException("a product page needs its own executor, not the common pool");
        }
        this.clients = Objects.requireNonNull(clients);
        this.timeouts = Objects.requireNonNull(timeouts);
        this.observer = Objects.requireNonNull(observer);
        this.stages = new PageStages(executor, observer);
    }

    public CompletableFuture<ProductPage> load(String productId) {
        CompletableFuture<Price> price =
                critical(productId, call(PagePart.PRICE, () -> clients.price().price(productId)));
        CompletableFuture<PartResult<Stock>> stock = optional(
                call(PagePart.STOCK, () -> clients.stock().stock(productId)), timeouts.stock(), Stock.unknown());
        CompletableFuture<PartResult<List<Review>>> reviews = optional(
                call(PagePart.REVIEWS, () -> clients.reviews().reviews(productId)), timeouts.reviews(), List.of());
        CompletableFuture<ProductPage> page = stages.afterAll(
                "page:assemble",
                () -> assemble(productId, price.join(), stock.join(), reviews.join()),
                price,
                stock,
                reviews);
        failFast(price, page);
        return withDeadline(productId, page, List.of(price, stock, reviews));
    }

    private <T> DownstreamCall<T> call(PagePart part, Supplier<CompletableFuture<T>> client) {
        return DownstreamCall.start(part, client, stages);
    }

    // Critical part: its own timeout fails it, and any failure becomes the page's domain exception.
    private CompletableFuture<Price> critical(String productId, DownstreamCall<Price> call) {
        CompletableFuture<Price> answer =
                call.answer().orTimeout(timeouts.price().toNanos(), NANOSECONDS);
        CompletableFuture<Price> part = stages.recover(answer, "price:failure", failure -> {
            throw ProductPageUnavailableException.priceFailed(productId, unwrap(failure));
        });
        call.stopWhenDone(part);
        return part;
    }

    // Optional part: its own timeout completes it with the fallback, and a failure is replaced by the fallback.
    private <T> CompletableFuture<PartResult<T>> optional(DownstreamCall<T> call, Duration timeout, T fallback) {
        PagePart part = call.part();
        CompletableFuture<PartResult<T>> live = stages.<T, PartResult<T>>map(
                        call.answer(), part.label() + ":value", PartResult::live)
                .completeOnTimeout(PartResult.timedOut(part, fallback, timeout), timeout.toNanos(), NANOSECONDS);
        CompletableFuture<PartResult<T>> settled = stages.recover(
                live, part.label() + ":fallback", failure -> PartResult.failed(part, fallback, unwrap(failure)));
        call.stopWhenDone(settled);
        return settled;
    }

    private ProductPage assemble(
            String productId, Price price, PartResult<Stock> stock, PartResult<List<Review>> reviews) {
        List<Degradation> degradations = Stream.of(stock, reviews)
                .flatMap(part -> part.degradation().stream())
                .toList();
        degradations.forEach(degradation -> observer.degraded(productId, degradation));
        return new ProductPage(productId, price, stock.value(), reviews.value(), degradations);
    }

    // allOf (like thenCombine) waits for every input, even after one has failed (M13 §8): without this, a failed
    // price would fail the page only when the optional calls had answered or timed out.
    private void failFast(CompletableFuture<Price> price, CompletableFuture<ProductPage> page) {
        stages.whenDone(price, "price:fail-fast", () -> {
            if (price.state() == Future.State.FAILED) {
                page.completeExceptionally(price.exceptionNow());
            }
        });
    }

    private CompletableFuture<ProductPage> withDeadline(
            String productId, CompletableFuture<ProductPage> page, List<CompletableFuture<?>> parts) {
        page.orTimeout(timeouts.page().toNanos(), NANOSECONDS);
        return stages.recover(page, "page:failure", failure -> {
            parts.forEach(part -> part.cancel(false)); // each part's stopWhenDone then cancels its client's future
            throw pageFailure(productId, unwrap(failure));
        });
    }

    private ProductPageUnavailableException pageFailure(String productId, Throwable cause) {
        return switch (cause) {
            case ProductPageUnavailableException known -> known;
            case TimeoutException late ->
                ProductPageUnavailableException.deadlineExceeded(productId, timeouts.page(), late);
            default -> ProductPageUnavailableException.internal(productId, cause);
        };
    }

    private static Throwable unwrap(Throwable failure) {
        Throwable cause = failure;
        while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}
