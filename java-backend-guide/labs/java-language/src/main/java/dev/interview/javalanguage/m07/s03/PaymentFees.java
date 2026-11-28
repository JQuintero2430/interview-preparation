package dev.interview.javalanguage.m07.s03;

public final class PaymentFees {

    static final long CARD_FIXED_CENTS = 30;
    static final long CARD_BASIS_POINTS = 290;
    static final long BANK_TRANSFER_CENTS = 50;
    static final long WALLET_BASIS_POINTS = 150;

    private PaymentFees() {}

    // Exhaustive over the sealed interface: no default, so a new permitted type is a compile error here.
    public static long feeCents(Payment payment) {
        return switch (payment) {
            case Card card -> CARD_FIXED_CENTS + card.amountCents() * CARD_BASIS_POINTS / 10_000;
            case BankTransfer _ -> BANK_TRANSFER_CENTS;
            case Wallet wallet -> wallet.amountCents() * WALLET_BASIS_POINTS / 10_000;
        };
    }
}
