package dev.interview.jvm.m10.ex3;

// Keeps one session's price current. It references the session, so while the feed holds the listener, the session and
// its cart stay reachable too.
public record RepriceListener(RequestSession session) implements PriceListener {

    @Override
    public void onPrice(String sku, long cents) {
        session.reprice(cents);
    }
}
