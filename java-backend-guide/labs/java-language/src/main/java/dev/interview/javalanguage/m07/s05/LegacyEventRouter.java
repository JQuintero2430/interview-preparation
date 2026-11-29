package dev.interview.javalanguage.m07.s05;

// Java 17 style: an if/else chain of instanceof patterns. Nothing checks that it covers every kind, or its order.
public final class LegacyEventRouter {

    private LegacyEventRouter() {}

    public static Route route(OrderEvent event) {
        if (event instanceof Placed placed) {
            return placed.totalCents() >= EventRouter.REVIEW_THRESHOLD_CENTS ? Route.MANUAL_REVIEW : Route.FULFILMENT;
        } else if (event instanceof Paid) {
            return Route.LEDGER;
        } else if (event instanceof Cancelled cancelled) {
            String reason = cancelled.reason();
            return reason == null || reason.isBlank() ? Route.MANUAL_REVIEW : Route.REFUNDS;
        } else if (event == Lifecycle.ARCHIVED) {
            return Route.SKIP;
        } else if (event == Lifecycle.PURGED) {
            return Route.AUDIT;
        } else {
            // null (a message without payload) ends here, and so would a kind added later.
            return Route.SKIP;
        }
    }
}
