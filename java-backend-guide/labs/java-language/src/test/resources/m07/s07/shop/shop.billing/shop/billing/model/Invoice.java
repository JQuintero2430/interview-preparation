package shop.billing.model;

import shop.money.Money;

public final class Invoice {

    private final String number;
    private final Money total;

    public Invoice(String number, Money total) {
        this.number = number;
        this.total = total;
    }
}
