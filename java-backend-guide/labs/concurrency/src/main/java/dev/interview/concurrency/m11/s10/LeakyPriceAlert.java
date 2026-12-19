package dev.interview.concurrency.m11.s10;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

// BROKEN on purpose (M11 §10): the constructor lets "this" escape before the final field is assigned. The feed calls
// onPrice during subscribe, so onPrice reads thresholdInCents before the constructor writes it and sees the default 0
// (JLS §17.5.2), and the alert fires for a price that is below the real threshold. The final field guarantee of
// JLS §17.5 does not apply, because another party saw the object before its constructor finished.
public final class LeakyPriceAlert implements PriceListener {

    private final List<Long> triggeredPrices = new CopyOnWriteArrayList<>(); // field initializers run first
    private final long thresholdInCents;

    public LeakyPriceAlert(PriceFeed feed, long thresholdInCents) {
        feed.subscribe(this); // "this" escapes here, and the feed calls onPrice at once
        this.thresholdInCents = thresholdInCents;
    }

    @Override
    public void onPrice(long priceInCents) {
        if (priceInCents > thresholdInCents) {
            triggeredPrices.add(priceInCents);
        }
    }

    public long thresholdInCents() {
        return thresholdInCents;
    }

    public List<Long> triggeredPrices() {
        return List.copyOf(triggeredPrices);
    }
}
