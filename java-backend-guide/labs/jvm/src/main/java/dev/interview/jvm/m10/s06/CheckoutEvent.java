package dev.interview.jvm.m10.s06;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.Threshold;

// A business-level JFR event: one checkout, with the order it belongs to. Recorded next to the JVM's own events, so a
// slow checkout can be lined up with the GC pauses, lock waits and samples of the same seconds.
// Only primitives, String, Thread and Class fields are recorded (jdk.jfr.Event Javadoc); other field types are ignored.
// @Threshold sets the default: a recording that does not configure this event keeps only checkouts of 20 ms or more,
// so a fast hot path does not flood the recording. A recording can override it ("dev.interview.Checkout#threshold").
@Name("dev.interview.Checkout")
@Label("Checkout")
@Category("Orders")
@Description("One order placed through the checkout")
@Threshold("20 ms")
public class CheckoutEvent extends Event {

    @Label("Order id")
    String orderId;

    @Label("Items")
    int items;
}
