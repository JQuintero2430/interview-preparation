package dev.interview.concurrency.m11.s12;

import java.util.Objects;

// The bug (M11 §12): one instance serves every request thread, and it keeps "the current order" in a field. The
// field is shared mutable state with no protection, so a request that is slow in pricing can finish with the order
// id that another request wrote in the meantime. In a single-threaded test it is always right.
public final class StatefulCheckoutService implements CheckoutService {

    private final Pricing pricing;
    private Order currentOrder; // shared by every thread that calls checkout

    public StatefulCheckoutService(Pricing pricing) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
    }

    @Override
    public Receipt checkout(Order order) {
        currentOrder = order;
        long total = pricing.totalOf(currentOrder);
        return new Receipt(currentOrder.id(), total); // reads the field again: whose order is it now?
    }
}
