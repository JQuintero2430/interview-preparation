package dev.interview.javalanguage.m07.outputs;

import java.time.Duration;

// Module 07 Q07.08: a payment outcome as an algebraic data type. Each kind carries only its own data (records),
// the set of kinds is closed (sealed), and each operation is one exhaustive switch without default.
public final class Q07_08 {

    private Q07_08() {}

    public enum DeclineReason {
        INSUFFICIENT_FUNDS,
        CARD_EXPIRED,
        SUSPECTED_FRAUD,
        ISSUER_UNAVAILABLE
    }

    public sealed interface Outcome permits Approved, Declined, Pending {}

    public record Approved(String authorizationCode, long capturedCents) implements Outcome {}

    public record Declined(DeclineReason reason, boolean retryable) implements Outcome {}

    public record Pending(String challengeUrl, Duration expiresIn) implements Outcome {}

    // Presentation concern: lives in the web layer, not in the outcome types.
    public static int httpStatus(Outcome outcome) {
        return switch (outcome) {
            case Approved _ -> 200;
            case Declined(var reason, var _) when reason == DeclineReason.SUSPECTED_FRAUD -> 403;
            case Declined _ -> 402;
            case Pending _ -> 202;
        };
    }

    // Workflow concern: lives in the checkout service.
    public static String nextStep(Outcome outcome) {
        return switch (outcome) {
            case Approved(var code, var cents) -> "ship: captured " + cents + " cents, auth " + code;
            case Declined(var reason, var retryable) when retryable -> "retry later: " + reason;
            case Declined(var reason, var _) -> "ask for another payment method: " + reason;
            case Pending(var url, var expiresIn) -> "redirect to " + url + " within " + expiresIn.toMinutes() + " min";
        };
    }
}
