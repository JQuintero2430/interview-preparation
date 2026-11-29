package shop.billing.api;

import java.util.Map;
import shop.billing.internal.TaxTable;
import shop.billing.model.Invoice;
import shop.mapper.FieldMapper;
import shop.money.Money;

public final class Billing {

    private Billing() {}

    public static Money totalWithTax(Money net) {
        return net.plus(TaxTable.taxOn(net));
    }

    public static Map<String, Object> describe(String number, Money net) throws IllegalAccessException {
        return FieldMapper.toMap(new Invoice(number, totalWithTax(net)));
    }
}
