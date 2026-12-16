package dev.interview.jvm.m10.ex3;

// Called by the PriceFeed for every price change.
@FunctionalInterface
public interface PriceListener {

    void onPrice(String sku, long cents);
}
