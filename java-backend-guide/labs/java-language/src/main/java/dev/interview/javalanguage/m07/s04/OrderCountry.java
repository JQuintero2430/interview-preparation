package dev.interview.javalanguage.m07.s04;

import java.util.Optional;

// Reads the shipping country out of a message payload of unknown type with one nested record pattern.
// var _ is the same as the match-all pattern _ (JLS 25 §14.30.1); the lab's formatter cannot parse a bare _ here.
public final class OrderCountry {

    private OrderCountry() {}

    public static Optional<String> countryOf(Object payload) {
        if (payload instanceof Order(var _, Customer(var _, Address(var _, String country)), var _)) {
            // String is total for the String component, so a null country matches too.
            return Optional.ofNullable(country);
        }
        return Optional.empty();
    }
}
