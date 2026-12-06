package dev.interview.jvm.m08.ex2;

import java.util.Comparator;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// One shared table of the ISO 4217 currencies the JDK knows, so an entry stores a 2-byte index instead of a
// reference to a code string. Currencies without minor units (gold, special drawing rights) are left out, because
// a price in minor units needs a fixed number of fraction digits.
public final class CurrencyTable {

    private static final List<Currency> CURRENCIES = Currency.getAvailableCurrencies().stream()
            .filter(currency -> currency.getDefaultFractionDigits() >= 0)
            .sorted(Comparator.comparing(Currency::getCurrencyCode))
            .toList();

    private static final Map<String, Short> INDEX = IntStream.range(0, CURRENCIES.size())
            .boxed()
            .collect(Collectors.toUnmodifiableMap(i -> CURRENCIES.get(i).getCurrencyCode(), Integer::shortValue));

    private static final Function<String, IllegalArgumentException> UNKNOWN =
            code -> new IllegalArgumentException("unknown currency " + code);

    private CurrencyTable() {}

    public static short indexOf(String code) {
        Short index = INDEX.get(code);
        if (index == null) {
            throw UNKNOWN.apply(code);
        }
        return index;
    }

    // Interned, so a code read back from the table is the same String object as the literal "EUR".
    public static String code(short index) {
        return CURRENCIES.get(index).getCurrencyCode().intern();
    }

    // 100 for EUR (2 fraction digits), 1 for JPY (0), 1,000 for KWD (3).
    public static long minorUnitsPerMajor(short index) {
        return Math.powExact(10L, CURRENCIES.get(index).getDefaultFractionDigits());
    }
}
