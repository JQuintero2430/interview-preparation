package dev.interview.jvm.m08.ex2;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

// The redesign of PriceEntry: one object with primitive fields and one int[], instead of a record whose five
// references lead to eight more objects. Its public behavior is PriceEntry's: the same accessor values, equality
// that agrees with PriceEntry's, and a lossless round trip. Timestamps are whole seconds in UTC and prices have at
// most the currency's fraction digits; anything else is rejected instead of being rounded.
public final class CompactPriceEntry {

    private final long id;
    private final long priceMinor;
    private final long epochSecond;
    private final short currency;
    private final int[] tiers;

    private CompactPriceEntry(long id, long priceMinor, short currency, long epochSecond, int[] tiers) {
        this.id = id;
        this.priceMinor = priceMinor;
        this.currency = currency;
        this.epochSecond = epochSecond;
        this.tiers = tiers;
    }

    public static CompactPriceEntry from(PriceEntry entry) {
        short currency = CurrencyTable.indexOf(entry.currency());
        return new CompactPriceEntry(
                entry.id(),
                toMinorUnits(entry.price(), currency),
                currency,
                toEpochSecond(entry.timestamp()),
                toIntArray(entry.tiers()));
    }

    public PriceEntry toPriceEntry() {
        return new PriceEntry(id, price(), currency(), timestamp(), tiers());
    }

    public long id() {
        return id;
    }

    public double price() {
        return (double) priceMinor / CurrencyTable.minorUnitsPerMajor(currency);
    }

    public long priceMinor() {
        return priceMinor;
    }

    public String currency() {
        return CurrencyTable.code(currency);
    }

    public LocalDateTime timestamp() {
        return LocalDateTime.ofEpochSecond(epochSecond, 0, ZoneOffset.UTC);
    }

    // A fresh list each time: handing out the array itself would let a caller change a cached entry.
    public List<Integer> tiers() {
        return Arrays.stream(tiers).boxed().toList();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof CompactPriceEntry that
                && id == that.id
                && priceMinor == that.priceMinor
                && currency == that.currency
                && epochSecond == that.epochSecond
                && Arrays.equals(tiers, that.tiers);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, priceMinor, currency, epochSecond, Arrays.hashCode(tiers));
    }

    @Override
    public String toString() {
        return "CompactPriceEntry[id=%d, price=%s %s, timestamp=%s, tiers=%s]"
                .formatted(id, price(), currency(), timestamp(), Arrays.toString(tiers));
    }

    // Exact or rejected: 12.34 EUR becomes 1234, while 12.345 EUR, which has no exact minor-unit value, fails.
    private static long toMinorUnits(double price, short currency) {
        long perMajor = CurrencyTable.minorUnitsPerMajor(currency);
        long minor = Math.round(price * perMajor);
        if ((double) minor / perMajor != price) {
            throw new IllegalArgumentException(
                    "price " + price + " has more fraction digits than " + CurrencyTable.code(currency) + " allows");
        }
        return minor;
    }

    // A plain loop, so a cache refresh allocates the entry and this array and nothing else (CacheEntrySizeTest
    // measures exactly one entry's retained size per refresh).
    private static int[] toIntArray(List<Integer> values) {
        int[] array = new int[values.size()];
        for (int i = 0; i < array.length; i++) {
            array[i] = values.get(i);
        }
        return array;
    }

    private static long toEpochSecond(LocalDateTime timestamp) {
        if (timestamp.getNano() != 0) {
            throw new IllegalArgumentException("timestamp " + timestamp + " is not a whole second");
        }
        return timestamp.toEpochSecond(ZoneOffset.UTC);
    }
}
