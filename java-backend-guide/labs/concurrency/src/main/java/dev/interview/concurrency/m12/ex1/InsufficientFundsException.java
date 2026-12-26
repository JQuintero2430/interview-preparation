package dev.interview.concurrency.m12.ex1;

// Exercise 12.1's domain exception: the source account cannot cover the transfer. It is thrown while both locks are
// held and before anything has changed, so the transfer moves nothing and the locks are released on the way out.
public final class InsufficientFundsException extends RuntimeException {

    private final long accountId;
    private final long balanceCents;
    private final long requestedCents;

    public InsufficientFundsException(long accountId, long balanceCents, long requestedCents) {
        super("account " + accountId + " holds " + balanceCents + " cents, " + requestedCents + " requested");
        this.accountId = accountId;
        this.balanceCents = balanceCents;
        this.requestedCents = requestedCents;
    }

    public long accountId() {
        return accountId;
    }

    public long balanceCents() {
        return balanceCents;
    }

    public long requestedCents() {
        return requestedCents;
    }
}
