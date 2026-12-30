package dev.interview.concurrency.m13.s08;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

// Builds a product page from three downstream services (M13 §8). loadSequentially waits for each call in turn, so
// its latency is the sum of the three. load starts the catalog and review calls at once, starts the price call as
// soon as the catalog answer gives the sku (thenCompose: the next step is itself an asynchronous call), and
// combines the three answers when all have arrived. Every blocking call runs on the executor the caller provides,
// never on the common pool.
public final class ProductPageService {

    private final CatalogClient catalog;
    private final PricingClient pricing;
    private final ReviewClient reviews;
    private final Executor executor;

    public ProductPageService(CatalogClient catalog, PricingClient pricing, ReviewClient reviews, Executor executor) {
        this.catalog = Objects.requireNonNull(catalog);
        this.pricing = Objects.requireNonNull(pricing);
        this.reviews = Objects.requireNonNull(reviews);
        this.executor = Objects.requireNonNull(executor);
    }

    public ProductPage loadSequentially(String id) {
        Product product = catalog.product(id);
        Price price = pricing.price(product.sku());
        Rating rating = reviews.rating(id);
        return new ProductPage(product, price, rating);
    }

    public CompletableFuture<ProductPage> load(String id) {
        CompletableFuture<Product> product = call(() -> catalog.product(id));
        CompletableFuture<Rating> rating = call(() -> reviews.rating(id));
        CompletableFuture<Price> price = product.thenCompose(p -> call(() -> pricing.price(p.sku())));
        return product.thenCombine(price, PricedProduct::new)
                .thenCombine(rating, (priced, r) -> new ProductPage(priced.product(), priced.price(), r));
    }

    public CompletableFuture<List<ProductPage>> loadAll(List<String> ids) {
        return Futures.allAsList(ids.stream().map(this::load).toList());
    }

    private <T> CompletableFuture<T> call(Supplier<T> blockingCall) {
        return CompletableFuture.supplyAsync(blockingCall, executor);
    }

    private record PricedProduct(Product product, Price price) {}
}
