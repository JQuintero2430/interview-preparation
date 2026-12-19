package dev.interview.concurrency.m11.s12;

import java.util.Objects;

// The fix (M11 §12): the per-request data stays in parameters and locals, which each thread has on its own stack.
// The only field is a final reference to a collaborator that is itself safe to share, so the service has no shared
// mutable state of its own and needs no lock.
public final class StatelessCheckoutService implements CheckoutService {

    private final Pricing pricing;

    public StatelessCheckoutService(Pricing pricing) {
        this.pricing = Objects.requireNonNull(pricing, "pricing");
    }

    @Override
    public Receipt checkout(Order order) {
        long total = pricing.totalOf(order);
        return new Receipt(order.id(), total);
    }
}
