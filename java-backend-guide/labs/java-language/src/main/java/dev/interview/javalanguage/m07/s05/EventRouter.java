package dev.interview.javalanguage.m07.s05;

public final class EventRouter {

    static final long REVIEW_THRESHOLD_CENTS = 1_000_000;

    private EventRouter() {}

    // Exhaustive over the sealed interface without default: a new event kind is a compile error here.
    // Labels are ordered: case null first, then each guarded label before the unguarded one for the same type.
    public static Route route(OrderEvent event) {
        return switch (event) {
            case null -> Route.SKIP;
            case Placed placed when placed.totalCents() >= REVIEW_THRESHOLD_CENTS -> Route.MANUAL_REVIEW;
            case Placed _ -> Route.FULFILMENT;
            case Paid _ -> Route.LEDGER;
            case Cancelled(var _, String reason) when reason == null || reason.isBlank() -> Route.MANUAL_REVIEW;
            case Cancelled _ -> Route.REFUNDS;
            case Lifecycle.ARCHIVED -> Route.SKIP;
            case Lifecycle.PURGED -> Route.AUDIT;
        };
    }
}
