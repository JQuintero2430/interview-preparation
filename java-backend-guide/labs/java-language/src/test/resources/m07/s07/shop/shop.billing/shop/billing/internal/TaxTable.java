package shop.billing.internal;

import shop.money.Money;

public final class TaxTable {

    private TaxTable() {}

    public static Money taxOn(Money net) {
        return new Money(net.cents() * 19 / 100, net.currency());
    }
}
