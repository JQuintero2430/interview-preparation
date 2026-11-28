package dev.interview.javalanguage.m07.s03;

public final class LegacyPaymentFees {

    private LegacyPaymentFees() {}

    // The pre-sealed dispatch: javac cannot tell whether the chain covers every subtype, so the last
    // line is the only place a forgotten type shows up, and only at run time.
    public static long feeCents(Payment payment) {
        if (payment instanceof Card) {
            Card card = (Card) payment;
            return PaymentFees.CARD_FIXED_CENTS + card.amountCents() * PaymentFees.CARD_BASIS_POINTS / 10_000;
        }
        if (payment instanceof BankTransfer) {
            return PaymentFees.BANK_TRANSFER_CENTS;
        }
        if (payment instanceof Wallet) {
            return payment.amountCents() * PaymentFees.WALLET_BASIS_POINTS / 10_000;
        }
        throw new IllegalArgumentException(
                "unknown payment type " + payment.getClass().getName());
    }
}
