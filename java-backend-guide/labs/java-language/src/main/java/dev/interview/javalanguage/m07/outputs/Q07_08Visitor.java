package dev.interview.javalanguage.m07.outputs;

import dev.interview.javalanguage.m07.outputs.Q07_08.DeclineReason;
import java.time.Duration;

// Module 07 Q07.08: the same outcome with the Visitor pattern, the pre-Java 17 way to get "every kind handled,
// checked by the compiler". Each kind needs accept(), and each operation is a class.
public final class Q07_08Visitor {

    private Q07_08Visitor() {}

    public interface OutcomeVisitor<R> {
        R visitApproved(Approved approved);

        R visitDeclined(Declined declined);

        R visitPending(Pending pending);
    }

    public interface Outcome {
        <R> R accept(OutcomeVisitor<R> visitor);
    }

    public record Approved(String authorizationCode, long capturedCents) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitApproved(this);
        }
    }

    public record Declined(DeclineReason reason, boolean retryable) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitDeclined(this);
        }
    }

    public record Pending(String challengeUrl, Duration expiresIn) implements Outcome {
        @Override
        public <R> R accept(OutcomeVisitor<R> visitor) {
            return visitor.visitPending(this);
        }
    }

    static final class HttpStatus implements OutcomeVisitor<Integer> {
        @Override
        public Integer visitApproved(Approved approved) {
            return 200;
        }

        @Override
        public Integer visitDeclined(Declined declined) {
            return declined.reason() == DeclineReason.SUSPECTED_FRAUD ? 403 : 402;
        }

        @Override
        public Integer visitPending(Pending pending) {
            return 202;
        }
    }

    public static int httpStatus(Outcome outcome) {
        return outcome.accept(new HttpStatus());
    }
}
