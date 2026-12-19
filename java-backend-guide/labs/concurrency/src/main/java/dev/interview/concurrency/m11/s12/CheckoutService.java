package dev.interview.concurrency.m11.s12;

// A checkout step (M11 §12). In a Spring application each implementation would be one singleton bean, called by
// every request thread at once.
public interface CheckoutService {

    Receipt checkout(Order order);
}
