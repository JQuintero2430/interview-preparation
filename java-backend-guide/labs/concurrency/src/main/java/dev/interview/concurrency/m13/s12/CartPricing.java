package dev.interview.concurrency.m13.s12;

import java.util.List;

// The two remote calls a cart total needs (M13 §12): first the cart's items, then one price per item. Both block the
// calling thread until the dependency answers, like a JDBC query or a synchronous HTTP client.
public interface CartPricing {

    List<String> items(String cartId);

    long price(String item);
}
