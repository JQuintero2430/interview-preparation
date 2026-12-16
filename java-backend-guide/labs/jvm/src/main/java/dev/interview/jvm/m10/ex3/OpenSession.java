package dev.interview.jvm.m10.ex3;

import dev.interview.jvm.m10.ex3.PriceFeed.Subscription;

// A session together with the subscription that keeps it priced: whoever owns the pair owns the cleanup, so closing it
// takes the listener out of the feed.
record OpenSession(RequestSession session, Subscription subscription) implements AutoCloseable {

    @Override
    public void close() {
        subscription.close();
    }
}
