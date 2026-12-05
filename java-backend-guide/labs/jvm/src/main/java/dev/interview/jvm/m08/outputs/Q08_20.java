package dev.interview.jvm.m08.outputs;

// Q08.20 (Concept): an instance method small enough to read in full with javap -c -v: `this` in slot 0, a field read
// through a constant-pool Fieldref, an int widened to long, a long that takes two slots, and an inlined constant.
public final class Q08_20 {

    static final long SHIPPING_CENTS = 499;

    private final long unitCents;

    public Q08_20(long unitCents) {
        this.unitCents = unitCents;
    }

    public long total(int quantity) {
        long subtotal = unitCents * quantity;
        return subtotal + SHIPPING_CENTS;
    }
}
