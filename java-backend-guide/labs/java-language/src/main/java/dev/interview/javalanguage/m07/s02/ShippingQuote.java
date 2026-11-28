package dev.interview.javalanguage.m07.s02;

public final class ShippingQuote {

    static final int OVERSIZED_BASE_CENTS = 2_000;
    static final int CENTS_PER_EXTRA_KILO = 150;
    static final int INCLUDED_GRAMS = 10_000;

    private ShippingQuote() {}

    // A switch expression: one value per size, no fall-through, and no default, so a new
    // ParcelSize constant makes this method fail to compile until someone prices it.
    public static int priceCents(ParcelSize size, int weightGrams) {
        return switch (size) {
            case SMALL, MEDIUM -> 450;
            case LARGE -> 900;
            case OVERSIZED -> {
                int extraKilos = Math.ceilDiv(Math.max(0, weightGrams - INCLUDED_GRAMS), 1_000);
                yield OVERSIZED_BASE_CENTS + extraKilos * CENTS_PER_EXTRA_KILO;
            }
        };
    }
}
