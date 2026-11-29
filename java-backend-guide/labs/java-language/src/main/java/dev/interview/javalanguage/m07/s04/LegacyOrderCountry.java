package dev.interview.javalanguage.m07.s04;

import java.util.Optional;

// The pre-Java 16 form of OrderCountry: a type test, a cast and a null check per level.
public final class LegacyOrderCountry {

    private LegacyOrderCountry() {}

    public static Optional<String> countryOf(Object payload) {
        if (!(payload instanceof Order)) {
            return Optional.empty();
        }
        Customer customer = ((Order) payload).customer();
        if (customer == null || customer.address() == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(customer.address().countryCode());
    }
}
