package shop.app;

import shop.billing.api.Billing;
import shop.money.Money;

public final class Main {

    private Main() {}

    public static String run() throws IllegalAccessException {
        Money net = new Money(10_000, "EUR");
        return Billing.totalWithTax(net) + " " + Billing.describe("INV-7", net);
    }
}
