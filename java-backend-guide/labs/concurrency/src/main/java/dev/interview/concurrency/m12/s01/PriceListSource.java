package dev.interview.concurrency.m12.s01;

// The slow dependency behind the M12 §1 caches: a remote call that can take seconds when the pricing service is
// under load.
@FunctionalInterface
public interface PriceListSource {

    PriceList fetch();
}
