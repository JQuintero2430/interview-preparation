package dev.interview.jvm.m10.ex3;

// The state a checkout keeps per request: the cart, serialized, and the last price seen for it.
public final class RequestSession {

    private final long requestId;
    private final byte[] cart;
    private volatile long lastPriceCents;

    public RequestSession(long requestId, int cartBytes) {
        this.requestId = requestId;
        this.cart = new byte[cartBytes];
    }

    public long requestId() {
        return requestId;
    }

    public int cartBytes() {
        return cart.length;
    }

    public long lastPriceCents() {
        return lastPriceCents;
    }

    void reprice(long cents) {
        lastPriceCents = cents;
    }
}
