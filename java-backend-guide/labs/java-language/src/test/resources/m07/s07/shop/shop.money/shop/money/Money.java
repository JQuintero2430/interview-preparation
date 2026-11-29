package shop.money;

public record Money(long cents, String currency) {

    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException(currency + " vs " + other.currency);
        }
        return new Money(cents + other.cents, currency);
    }
}
