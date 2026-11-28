package dev.interview.javalanguage.m07.s02;

public final class LegacyShippingQuote {

    private LegacyShippingQuote() {}

    // The Java 8 form: a statement that assigns, one break per group, and a default that
    // definite assignment demands, which also turns a forgotten size into a runtime error.
    public static int priceCents(ParcelSize size, int weightGrams) {
        int cents;
        switch (size) {
            case SMALL:
            case MEDIUM:
                cents = 450;
                break;
            case LARGE:
                cents = 900;
                break;
            case OVERSIZED:
                int extraKilos = Math.ceilDiv(Math.max(0, weightGrams - ShippingQuote.INCLUDED_GRAMS), 1_000);
                cents = ShippingQuote.OVERSIZED_BASE_CENTS + extraKilos * ShippingQuote.CENTS_PER_EXTRA_KILO;
                break;
            default:
                throw new IllegalArgumentException("unpriced size " + size);
        }
        return cents;
    }
}
