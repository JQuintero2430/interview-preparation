package dev.interview.jvm.m10.s06;

// Wraps the work of one checkout in a CheckoutEvent. begin() and end() time the work; shouldCommit() is false when no
// recording has the event enabled, or when the duration is below the recording's threshold, so the fields are filled
// only for events that will be written.
public final class Checkout {

    private Checkout() {}

    public static long place(String orderId, int items) {
        var event = new CheckoutEvent();
        event.begin();
        long total = PricingWork.quote(items * 1_000L);
        event.end();
        if (event.shouldCommit()) {
            event.orderId = orderId;
            event.items = items;
            event.commit();
        }
        return total;
    }
}
